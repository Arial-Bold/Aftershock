package aftershock;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/** What the person gives: the .iso of the disc, the archive it came in, or a folder with one of them. */
final class Input {
    private static final Pattern IMAGE = Pattern.compile(".*\\.(iso|bin|img)", Pattern.CASE_INSENSITIVE);
    private static final String GIVE = "Give Aftershock the .iso of your disc, or the .7z or .zip it came in.";
    /** no image of this game is smaller (the whole disc is 2.8 GB): what is, is something else */
    private static final long LEAST = 64L << 20;
    /** the whole disc, in megabytes */
    static final int DISC_MB = 2670;

    /** What kind of thing it is, for the checklist. */
    static String kind(File f) {
        String n = f.getName().toLowerCase(Locale.ROOT);
        return f.isDirectory() ? "Folder" : n.endsWith(".7z") ? "7z archive" : n.endsWith(".zip") ? "Zip archive" : "Disc image";
    }

    static void validate(File f) throws Job.Problem {
        if (!f.exists()) throw new Job.Problem("There is nothing at " + f.getPath() + ".", GIVE);
        String n = f.getName().toLowerCase(Locale.ROOT);
        if (n.matches(".*\\.(chd|cso|zso|gz)"))
            throw new Job.Problem("Aftershock can't read " + n.substring(n.lastIndexOf('.')) + " files.", "Turn it back into an .iso first, then give Aftershock that.");
        if (n.endsWith(".rar"))
            throw new Job.Problem("Aftershock can't open .rar archives.", "Unpack it first, then give Aftershock the .iso.");
        if (f.isFile() && !archive(n) && !image(n)) throw new Job.Problem(f.getName() + " is not a disc image.", GIVE);
    }

    /** The disc as a file: the one given, or unpacked to `tmp`. */
    static File image(File in, File tmp, Job job) throws IOException, Job.Problem {
        if (in.isDirectory()) return inFolder(in, tmp, job);
        if (!archive(in.getName())) return in;
        if (!unpack(in, in.getName(), tmp, job, 1)) throw nothing(in);
        return tmp;
    }

    /** the largest image in a folder or one level down (archives often unpack into a folder of their own); null if there is none */
    private static File largest(File dir, List<File> archives) {
        File best = null;
        List<File> all = new ArrayList<>();
        for (File f : list(dir)) if (f.isDirectory()) all.addAll(List.of(list(f))); else all.add(f);
        for (File f : all) {
            if (!f.isFile()) continue;
            if (image(f.getName()) && f.length() >= LEAST && (best == null || f.length() > best.length())) best = f;
            if (archive(f.getName())) archives.add(f);
        }
        return best;
    }

    private static File inFolder(File dir, File tmp, Job job) throws IOException, Job.Problem {
        List<File> archives = new ArrayList<>();
        File image = largest(dir, archives);
        if (image != null) return image;
        archives.sort(Comparator.comparingLong(File::length).reversed());
        for (File f : archives) if (unpack(f, f.getName(), tmp, job, 1)) return tmp;
        throw new Job.Problem("There is no disc image in " + dir.getName() + ".", GIVE);
    }

    private static File[] list(File dir) {
        File[] l = dir.listFiles();
        return l == null ? new File[0] : l;
    }

    /** One file in an archive, whatever kind of archive that is. */
    private record Item(String name, long size, Source source) { }
    private interface Source { InputStream open() throws IOException; }

    /**
     * Unpacks the disc image from an archive to `tmp`: the largest one in it, or what is in an archive inside this one. False if there
     * is none of these.
     */
    private static boolean unpack(File in, String name, File tmp, Job job, int depth) throws IOException, Job.Problem {
        try {
            if (in.getName().toLowerCase(Locale.ROOT).endsWith(".7z")) try (SevenZFile z = SevenZFile.builder().setFile(in).get()) {
                List<Item> l = new ArrayList<>();
                for (SevenZArchiveEntry e : z.getEntries())
                    if (!e.isDirectory() && e.hasStream() && e.getName() != null) l.add(new Item(e.getName(), e.getSize(), () -> z.getInputStream(e)));
                return unpack(l, tmp, job, depth);
            }
            try (ZipFile z = new ZipFile(in, StandardCharsets.ISO_8859_1)) {
                List<Item> l = new ArrayList<>();
                for (Enumeration<? extends ZipEntry> i = z.entries(); i.hasMoreElements(); ) {
                    ZipEntry e = i.nextElement();
                    if (!e.isDirectory()) l.add(new Item(e.getName(), e.getSize(), () -> z.getInputStream(e)));
                }
                return unpack(l, tmp, job, depth);
            }
        } catch (org.apache.commons.compress.PasswordRequiredException e) {
            throw new Job.Problem("This archive has a password.", "Unpack it first, then give Aftershock the .iso.", e);
        } catch (org.apache.commons.compress.MemoryLimitException | OutOfMemoryError e) {
            throw new Job.Problem("This archive needs more memory than Aftershock has.", "Unpack it first, then give Aftershock the .iso.", e);
        } catch (IOException e) {
            String m = String.valueOf(e.getMessage());
            if (m.startsWith("Unsupported compression method") || m.contains("not yet supported") || m.contains("compression method"))
                throw new Job.Problem("This archive is packed in a way that Aftershock can't read.", "Unpack it first, then give Aftershock the .iso.", e);
            throw damaged(name, tmp, e);
        }
    }

    private static boolean unpack(List<Item> l, File tmp, Job job, int depth) throws IOException, Job.Problem {
        l.sort(Comparator.comparingLong(Item::size).reversed());
        for (Item i : l) if (image(i.name) && i.size >= LEAST) {
            try (InputStream s = i.source.open()) { copy(s, i.size, tmp, job); }
            return true;
        }
        if (depth < 4) for (Item i : l) if (archive(i.name) && inner(i, tmp, job, depth)) return true;
        return false;
    }

    /** the same from an archive inside an archive */
    private static boolean inner(Item a, File tmp, Job job, int depth) throws IOException, Job.Problem {
        boolean zip = a.name.toLowerCase(Locale.ROOT).endsWith(".zip");
        if (zip) try (InputStream raw = a.source.open(); Counter c = new Counter(raw); ZipInputStream z = new ZipInputStream(c, StandardCharsets.ISO_8859_1)) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {        // straight from one into the other, so that it takes no room on the drive
                Job.check(job);
                if (e.isDirectory() || !image(e.getName()) || e.getSize() >= 0 && e.getSize() < LEAST) continue;
                copy(z, -1, tmp, new Part(job, c, a.size));
                return true;
            }
        } catch (ZipException | IllegalArgumentException e) { /* some kinds of .zip can only be read as a file */ }
        Path parent = tmp.getAbsoluteFile().toPath().getParent(), p = Files.createTempFile(parent, ".aftershock-", zip ? ".zip" : ".7z");
        try {
            Runner.room(parent, (a.size >> 20) + (a.size > LEAST ? DISC_MB : 0));       // (a small one can't have the disc in it)
            try (InputStream s = a.source.open()) { copy(s, a.size, p.toFile(), job); }
            return unpack(p.toFile(), base(a.name), tmp, job, depth + 1);
        } finally { Files.deleteIfExists(p); }
    }

    /** counts what is read from the inner archive: its files don't always say how long they are */
    private static final class Counter extends java.io.FilterInputStream {
        long at;
        Counter(InputStream in) { super(in); }
        @Override public int read() throws IOException { int c = in.read(); if (c >= 0) at++; return c; }
        @Override public int read(byte[] b, int o, int n) throws IOException { int k = in.read(b, o, n); if (k > 0) at += k; return k; }
    }
    private record Part(Job job, Counter c, long size) implements Job {
        @Override public void start(Step s) { }
        @Override public void progress(Step s, long done, long total) { job.progress(s, c.at, size); }
        @Override public void done(Step s, String a) { }
        @Override public void skipped(Step s, String a) { }
        @Override public boolean cancelled() { return job.cancelled(); }
    }

    /** reading the archive failed: say so, unless it was the disk that is full or the run was stopped */
    private static Job.Problem damaged(String name, File tmp, IOException e) throws IOException {
        if (e instanceof java.io.InterruptedIOException || tmp.getAbsoluteFile().getParentFile().getUsableSpace() < 32L << 20) throw e;
        return new Job.Problem(name + " can't be unpacked. It may be damaged or cut short.",
            "Copy it again, or unpack it yourself and give Aftershock the .iso.", e);
    }

    private static Job.Problem nothing(File in) {
        return new Job.Problem("There is no disc image in " + in.getName() + ".", GIVE);
    }

    private static String base(String n) { return n.substring(Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\')) + 1); }
    private static boolean archive(String n) { return n.toLowerCase(Locale.ROOT).matches(".*\\.(7z|zip)"); }
    private static boolean image(String n) { return IMAGE.matcher(n).matches(); }
    /** whether it has to be unpacked first, which takes time and room */
    static boolean packed(File f) { return f.isDirectory() ? largest(f, new ArrayList<>()) == null : archive(f.getName()); }

    private static void copy(InputStream in, long size, File out, Job job) throws IOException {
        byte[] b = new byte[1 << 20];
        long at = 0;
        Path p = out.toPath();
        try (OutputStream o = Files.newOutputStream(p)) {
            for (int n; (n = in.read(b)) > 0; ) {
                o.write(b, 0, n);
                at += n;
                job.progress(Job.Step.IMAGE, at, size);
                Job.check(job);
            }
        }
    }
}
