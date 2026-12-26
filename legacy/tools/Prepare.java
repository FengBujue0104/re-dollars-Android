import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.jar.*;

/** Build-only. Keep the Android 2.x boot class loader's older BC classes out of the app. */
public class Prepare {
    static void write(DataOutputStream out, byte[] data) throws IOException {
        if (data.length > 65535) throw new IOException();
        out.writeShort(data.length);
        out.write(data);
    }
    public static void main(String[] args) throws Exception {
        Path out = Paths.get(args[0]);

        if (args[0].equals("--export-roots")) {
            KeyStore roots = KeyStore.getInstance("JKS");
            try (InputStream in = Files.newInputStream(Paths.get(System.getProperty("java.home"),"lib","security","cacerts"))) {
                roots.load(in, "changeit".toCharArray());
            }
            try (DataOutputStream data = new DataOutputStream(Files.newOutputStream(Paths.get("tools/public-roots.bin")))) {
                int count = 0;
                for (String alias : Collections.list(roots.aliases())) {
                    if (!alias.contains("[jdk]") || !roots.isCertificateEntry(alias)) continue;
                    X509Certificate x = (X509Certificate)roots.getCertificate(alias);
                    if (x.getBasicConstraints() < 0) continue;
                    write(data, x.getSubjectX500Principal().getEncoded());
                    write(data, x.getEncoded());
                    count++;
                }
                if (count == 0) throw new IllegalStateException("No public [jdk] roots in this JDK");
                System.out.println("Bundled JDK public roots: " + count);
            }
            return;
        }
        Files.copy(Paths.get("tools/public-roots.bin"),out.resolve("assets/roots.bin"),StandardCopyOption.REPLACE_EXISTING);
        if (args.length == 1) return;
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(out.resolve("relocated.jar")))) {
            for (int i=1; i<args.length; i++) {
                try (JarFile input = new JarFile(args[i])) {
                    for (JarEntry e : Collections.list(input.entries())) {
                        String name = e.getName();
                        if (!name.endsWith(".class") || !name.startsWith("org/bouncycastle/")) continue;
                        byte[] bytes;
                        try (InputStream in = input.getInputStream(e)) { bytes = in.readAllBytes(); }
                        // Equal-length package relocation preserves classfile UTF-8 lengths,
                        // including provider names loaded through reflection.
                        String body = new String(bytes, StandardCharsets.ISO_8859_1)
                            .replace("org/bouncycastle", "org/legacycrypto")
                            .replace("org.bouncycastle", "org.legacycrypto");
                        jar.putNextEntry(new JarEntry(name.replace("org/bouncycastle/", "org/legacycrypto/")));
                        jar.write(body.getBytes(StandardCharsets.ISO_8859_1));
                        jar.closeEntry();
                    }
                }
            }
        }
    }
}
