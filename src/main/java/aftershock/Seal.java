package aftershock;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * java -jar aftershock.jar --seal GAME SOURCE_FOLDER source.pack
 * Packs and locks a changed source tree again, for whoever looks after this repository. SOURCE_FOLDER is a folder Aftershock made;
 * its data/ (which holds the game's own data) stays out. The checksums of the disc's files are taken from GAME.
 */
final class Seal {
    static int run(List<String> a) {
        if (a.size() != 3) { System.err.println("aftershock --seal GAME SOURCE_FOLDER source.pack"); return 2; }
        Path tmp = null;
        try {
            tmp = Files.createTempFile(Path.of(a.get(2)).toAbsolutePath().getParent(), ".aftershock-", ".tmp");
            Map<String, byte[]> files = new LinkedHashMap<>();
            byte[] program, sums;
            try (Image t = new Image(Input.image(new File(a.get(0)), tmp.toFile(), Job.QUIET))) {
                Iso iso = new Iso(t);
                program = Runner.program(t, iso);
                sums = sums(t, iso);
            }
            Path root = Path.of(a.get(1));
            List<Path> all;
            try (Stream<Path> s = Files.walk(root)) { all = s.filter(Files::isRegularFile).sorted().toList(); }
            for (Path p : all) {
                String n = root.relativize(p).toString().replace('\\', '/');
                if (n.startsWith("data/") || n.startsWith("build/") || n.startsWith(".") || n.contains("__pycache__")) continue;
                files.put(n, Files.readAllBytes(p));
            }
            if (files.isEmpty()) throw new IOException("there is nothing in " + root);
            int count = files.size();
            files.put("!disc.sha256", sums);
            byte[] out = Vault.seal(program, files);
            Files.write(Path.of(a.get(2)), out);
            System.out.printf("%,d files, %,d bytes%n", count, out.length);
            return 0;
        } catch (Job.Problem e) {
            System.err.println(e.getMessage() + "\n" + e.todo);
        } catch (IOException | GeneralSecurityException e) {
            System.err.println("Stopped: " + e);
        } finally {
            if (tmp != null) try { Files.deleteIfExists(tmp); } catch (IOException e) { /* only a temporary file */ }
        }
        return 1;
    }

    /** "sha256  /PATH" for every file of the disc */
    private static byte[] sums(Image t, Iso iso) throws IOException {
        StringBuilder b = new StringBuilder();
        byte[] s = new byte[Image.SECTOR];
        for (Iso.Entry e : iso.files) {
            MessageDigest sha = Runner.sha();
            int left = e.size();
            for (int k = e.lba(); left > 0; k++, left -= Image.SECTOR) { t.read(k, s, 0); sha.update(s, 0, Math.min(left, Image.SECTOR)); }
            b.append(Runner.hex(sha.digest())).append("  ").append(e.path()).append('\n');
        }
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }
}
