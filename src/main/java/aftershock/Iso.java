package aftershock;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The disc's file system (ISO 9660): its files with where they start and how long they are. */
final class Iso {
    record Entry(int lba, int size, String path) { }

    final List<Entry> files = new ArrayList<>();
    /** What SYSTEM.CNF says: the program the console starts, such as SLUS_205.61, and its version. Empty if there is none. */
    final String product, version;
    private final Image image;

    Iso(Image t) throws IOException, Job.Problem {
        image = t;
        byte[] pvd = t.read(16, Image.SECTOR);
        if (!text(pvd, 1, 5).equals("CD001"))
            throw new Job.Problem("This is not an image of a disc: it has no file system.",
                "Give Aftershock the .iso of your disc, or the .7z or .zip it came in.");
        walk(le32(pvd, 156 + 2), le32(pvd, 156 + 10), "", 0);
        files.sort(Comparator.comparingInt(Entry::lba).thenComparingInt(Entry::size).thenComparing(Entry::path));
        Entry e = find("/SYSTEM.CNF");
        String cnf = e == null || e.size() > 1 << 16 ? "" : new String(t.read(e.lba(), e.size()), StandardCharsets.US_ASCII);
        product = value(cnf, "BOOT2\\s*=\\s*cdrom0:\\\\?([^;\\s]+)");
        version = value(cnf, "VER\\s*=\\s*(\\S+)");
    }

    private static String value(String cnf, String pattern) {
        Matcher m = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE).matcher(cnf);
        return m.find() ? m.group(1) : "";
    }

    private void walk(int lba, int length, String path, int depth) throws IOException {
        if (depth > 16 || length < 0 || length > 1 << 24) throw new IOException("damaged folder on the disc: " + path);
        byte[] d = image.read(lba, length);
        for (int o = 0; o < d.length; ) {
            int n = d[o] & 255;
            if (n == 0) { o = (o / Image.SECTOR + 1) * Image.SECTOR; continue; }
            if (n < 34 || o + n > d.length || 33 + (d[o + 32] & 255) > n) throw new IOException("damaged folder on the disc: " + path);
            int ext = le32(d, o + 2), size = le32(d, o + 10), flags = d[o + 25], nl = d[o + 32] & 255;
            if (!(nl == 1 && d[o + 33] >= 0 && d[o + 33] <= 1)) {
                String name = text(d, o + 33, nl);
                if (name.indexOf(';') >= 0) name = name.substring(0, name.indexOf(';'));
                if (!name.matches("[A-Za-z0-9_.!-]+") || name.matches("\\.+"))
                    throw new IOException("a name on the disc cannot be used: " + name);
                if ((flags & 2) != 0) walk(ext, size, path + "/" + name, depth + 1);
                else if (size < 0) throw new IOException("damaged folder on the disc: " + path);
                else files.add(new Entry(ext, size, path + "/" + name));
            }
            o += n;
        }
    }

    Entry find(String path) {
        for (Entry e : files) if (e.path().equalsIgnoreCase(path)) return e;
        return null;
    }

    static int le32(byte[] b, int o) { return b[o] & 255 | (b[o + 1] & 255) << 8 | (b[o + 2] & 255) << 16 | b[o + 3] << 24; }
    private static String text(byte[] b, int o, int n) { return new String(b, o, n, StandardCharsets.US_ASCII); }
}
