package aftershock;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** The whole run, from the file the person gives to the folder they get. */
final class Runner {
    /** The disc this source was made from: the North American version 1.00, by the SHA-256 of its program file. */
    static final String PROGRAM = "SLUS_205.61", PROGRAM_SHA256 = "89f851c7a6fa84245f6d0fb32bc78ce856d34b3252526670c13c789013aebc75";
    static final int PROGRAM_SIZE = 2416488;
    static final String FOLDER = "Disaster Report source";

    record Result(Path folder, int sourceFiles, int discFiles, List<String> differing) { }

    private final Job job;
    Runner(Job job) { this.job = job; }

    Result run(File in, File saveTo, boolean withDisc) throws IOException, Job.Problem {
        job.start(Job.Step.FILE);
        Input.validate(in);
        Path parent = saveTo.toPath();
        try { Files.createDirectories(parent); } catch (IOException e) {
            throw new Job.Problem("Nothing can be saved in " + saveTo.getPath() + ".", "Choose another folder to save to.", e);
        }
        if (!Files.isWritable(parent)) throw new Job.Problem("Nothing can be saved in " + saveTo.getPath() + ".", "Choose another folder to save to.");
        job.done(Job.Step.FILE, Input.kind(in));

        Path tmp = Files.createTempFile(parent, ".aftershock-", ".tmp"), work = null;
        try {
            job.start(Job.Step.IMAGE);
            boolean packed = Input.packed(in);
            room(parent, (packed ? Input.DISC_MB : 0L) + (withDisc ? Input.DISC_MB + 80 : 80));
            try (Image image = new Image(Input.image(in, tmp.toFile(), job))) {
                job.done(Job.Step.IMAGE, String.format("%,d sectors", image.sectors));

                job.start(Job.Step.PROGRAM);
                Iso iso = new Iso(image);
                byte[] program = program(image, iso);
                job.done(Job.Step.PROGRAM, "SLUS-20561, version " + iso.version);

                job.start(Job.Step.SOURCE);
                Map<String, byte[]> source = Vault.open(program);
                byte[] sums = source.remove("!disc.sha256");
                if (sums == null) throw new IOException("the packed source is not complete");
                Map<String, String> known = new HashMap<>();
                for (String l : new String(sums, StandardCharsets.UTF_8).split("\n")) if (l.length() > 66) known.put(l.substring(66), l.substring(0, 64));
                List<String> differing = new ArrayList<>();
                work = Files.createDirectory(parent.resolve(".aftershock-" + Long.toHexString(System.nanoTime())));
                int n = 0;
                for (Map.Entry<String, byte[]> e : source.entrySet()) {
                    Job.check(job);
                    write(work, e.getKey(), e.getValue());
                    job.progress(Job.Step.SOURCE, ++n, source.size());
                }
                job.done(Job.Step.SOURCE, String.format("%,d files", source.size()));

                job.start(Job.Step.DATA);
                int parts = programData(image, iso, program, Files.createDirectories(work.resolve("data/program")), known, differing);
                job.done(Job.Step.DATA, String.format("%,d files", parts));

                int discFiles = 0;
                if (withDisc) {
                    job.start(Job.Step.DISC);
                    discFiles = disc(image, iso, Files.createDirectories(work.resolve("data/disc")), known, differing);
                    job.done(Job.Step.DISC, String.format("%,d files", discFiles));
                } else job.skipped(Job.Step.DISC, "left out");

                job.start(Job.Step.CHECK);
                n = 0;
                for (Map.Entry<String, byte[]> e : source.entrySet()) {       // what is on the drive now against what was to be written
                    Job.check(job);
                    if (!Arrays.equals(Files.readAllBytes(work.resolve(e.getKey())), e.getValue()))
                        throw new IOException(e.getKey() + " was not saved correctly");
                    job.progress(Job.Step.CHECK, ++n, source.size());
                }
                Path out = free(parent);
                Files.move(work, out);
                work = null;
                job.done(Job.Step.CHECK, differing.isEmpty() ? "all match" : differing.size() + " differ");
                return new Result(out, source.size(), discFiles, differing);
            }
        } catch (java.io.EOFException e) {
            throw new Job.Problem("The disc image is cut short: part of the disc is missing.", "Make the image from your disc again, or unpack the archive it came in again.", e);
        } finally {
            Files.deleteIfExists(tmp);
            if (work != null) delete(work);
        }
    }

    /** The game's program from the disc, if it is the right one. */
    static byte[] program(Image image, Iso iso) throws IOException, Job.Problem {
        if (!iso.product.equalsIgnoreCase(PROGRAM))
            throw new Job.Problem("This disc is not the North American Disaster Report" + (iso.product.isEmpty() ? "." : ": it starts " + iso.product + "."),
                "The source belongs to SLUS-20561, version 1.00. The Japanese and European versions, and other games, don't fit it.");
        Iso.Entry e = iso.find("/" + PROGRAM);
        byte[] p = e == null || e.size() != PROGRAM_SIZE ? new byte[0] : image.read(e.lba(), e.size());
        if (!hex(sha().digest(p)).equals(PROGRAM_SHA256))
            throw new Job.Problem("The game's program on this disc is not the original one. It may be patched or damaged.",
                "Use an image of your own disc without any patches (undubs and translations change the program).");
        return p;
    }

    /** data/program: the program file and the 71 level files as they are, with a list of where each one lies in the game's memory. */
    private int programData(Image image, Iso iso, byte[] program, Path out, Map<String, String> known, List<String> differing) throws IOException {
        Files.write(out.resolve(PROGRAM), program);
        StringBuilder list = new StringBuilder("""
            # The program and level files, and where the game has them in its memory. All numbers but the size are hexadecimal.
            # The C reads its tables and texts at these addresses. A program that uses the C puts the bytes there first.
            # A level file is copied as a whole, its 64-byte header too; one level is in memory at a time. Memory from "to" up to "zero to" starts as 0.
            # file                 size      from in the file   to memory  to        zero to
            """);
        int table = Iso.le32(program, 28);                      // the ELF's first segment is the program; the others only keep room for the levels
        int at = Iso.le32(program, table + 4), to = Iso.le32(program, table + 8), size = Iso.le32(program, table + 16), room = Iso.le32(program, table + 20);
        row(list, PROGRAM, size, at, to, to + size, to + room);
        List<Iso.Entry> levels = new ArrayList<>();
        for (Iso.Entry e : iso.files) if (e.path().matches("/MAP\\d\\d/BIN/[^/]+\\.BIN")) levels.add(e);
        levels.sort(java.util.Comparator.comparing(Iso.Entry::path));
        Files.createDirectories(out.resolve("levels"));
        int n = 1;
        for (Iso.Entry e : levels) {
            Job.check(job);
            byte[] b = image.read(e.lba(), e.size());
            String name = e.path().substring(e.path().lastIndexOf('/') + 1);
            Files.write(out.resolve("levels").resolve(name), b);
            if (!hex(sha().digest(b)).equals(known.get(e.path()))) differing.add(e.path());
            if (b.length >= 64 && Iso.le32(b, 0) == 0x336f574d) {       // "MWo3": address, size of the code, of the data and of what starts as 0
                int base = Iso.le32(b, 8);
                row(list, "levels/" + name, b.length, 0, base, base + b.length, base + b.length + Iso.le32(b, 20));
            }
            job.progress(Job.Step.DATA, ++n, levels.size() + 1);
        }
        Files.writeString(out.resolve("MEMORY.txt"), list, StandardCharsets.US_ASCII);
        return n;
    }

    private static void row(StringBuilder b, String name, int size, int at, int to, int end, int zero) {
        b.append(String.format("%-22s %8d  %-17x  %-9x  %-8x  %x\n", name, size, at, to, end, zero));
    }

    /** The disc as a folder: the files as they are, and what else is on it, so that it can be put together again. */
    private int disc(Image image, Iso iso, Path out, Map<String, String> known, List<String> differing) throws IOException {
        long total = image.sectors, at = 0;
        boolean[] owned = new boolean[image.sectors];
        StringBuilder layout = new StringBuilder("# The disc, " + image.sectors + " sectors of 2048 bytes; then first sector, size, path\nsectors " + image.sectors + "\n");
        byte[] s = new byte[Image.SECTOR];
        MessageDigest sha = sha();
        for (Iso.Entry e : iso.files) {
            Path p = out.resolve("files" + e.path());
            Files.createDirectories(p.getParent());
            try (OutputStream o = new BufferedOutputStream(Files.newOutputStream(p), 1 << 20)) {
                int left = e.size();
                for (int k = e.lba(); left > 0; k++, left -= Image.SECTOR) {
                    image.read(k, s, 0);
                    owned[k] = true;
                    int n = Math.min(left, Image.SECTOR);
                    o.write(s, 0, n);
                    sha.update(s, 0, n);
                    if ((++at & 1023) == 0) { job.progress(Job.Step.DISC, at, total); Job.check(job); }
                }
            }
            if (!hex(sha.digest()).equals(known.get(e.path())) && !differing.contains(e.path())) differing.add(e.path());
            layout.append(e.lba()).append(' ').append(e.size()).append(' ').append(e.path()).append('\n');
        }
        Files.writeString(out.resolve("layout.txt"), layout, StandardCharsets.US_ASCII);
        byte[] zero = new byte[Image.SECTOR];
        try (OutputStream rest = new BufferedOutputStream(Files.newOutputStream(out.resolve("sectors.bin")))) {
            for (int i = 0; i < image.sectors; i++) {
                if (owned[i]) continue;
                if ((++at & 4095) == 0) { job.progress(Job.Step.DISC, Math.min(at, total), total); Job.check(job); }
                image.read(i, s, 0);
                if (Arrays.equals(s, zero)) continue;
                rest.write(i); rest.write(i >> 8); rest.write(i >> 16); rest.write(i >> 24);
                rest.write(s);
            }
        }
        return iso.files.size();
    }

    private static void write(Path root, String name, byte[] data) throws IOException {
        Path p = root.resolve(name).normalize();
        if (!p.startsWith(root)) throw new IOException("bad name " + name);
        Files.createDirectories(p.getParent());
        Files.write(p, data);
    }

    static void room(Path p, long mb) throws IOException, Job.Problem {
        long have = Files.getFileStore(p).getUsableSpace() >> 20;
        if (have > 0 && have < mb)
            throw new Job.Problem(String.format("There isn't enough room: %,d MB are free, %,d MB are needed.", have, mb),
                "Free some space or choose a folder on another drive.");
    }

    private static Path free(Path parent) {
        Path p = parent.resolve(FOLDER);
        for (int i = 2; Files.exists(p); i++) p = parent.resolve(FOLDER + " " + i);
        return p;
    }

    private static void delete(Path root) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException { Files.delete(f); return FileVisitResult.CONTINUE; }
            @Override public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException { Files.delete(d); return FileVisitResult.CONTINUE; }
        });
    }

    static MessageDigest sha() {
        try { return MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    static String hex(byte[] b) { return HexFormat.of().formatHex(b); }
}
