package dev.customtts.setup;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.function.IntConsumer;

final class Payload {
    enum State {
        MISSING, UPDATE, READY, NEWER, DIFFERENT_BUILD, OTHER_SIGNER, DISABLED, UNKNOWN;

        boolean ready() { return this == READY || this == NEWER; }
        boolean installable() { return this == MISSING || this == UPDATE; }
    }

    final String key, title, name, version, sha256, signer;
    final long code, bytes;
    private final List<String> installedAlternatives;

    Payload(Properties p, String key) {
        this.key = key;
        title = p.getProperty(key + ".title");
        name = p.getProperty(key + ".package");
        version = p.getProperty(key + ".version");
        code = Long.parseLong(p.getProperty(key + ".code"));
        bytes = Long.parseLong(p.getProperty(key + ".bytes"));
        sha256 = p.getProperty(key + ".sha256");
        signer = p.getProperty(key + ".signer");
        installedAlternatives = Arrays.asList(p.getProperty(key + ".installedAlternatives", "").split(","));
    }

    State classify(boolean enabled, String cert, long installed, boolean matches) {
        if (!signer.equals(cert)) return State.OTHER_SIGNER;
        if (!enabled) return State.DISABLED;
        if (installed > code) return State.NEWER;
        if (installed < code) return State.UPDATE;
        if (matches) return State.READY;
        // A different Maps patch may share this version code. Never replace it automatically.
        return State.DIFFERENT_BUILD;
    }

    static int next(State services, State maps) {
        if (services.installable()) return maps.installable() || maps.ready() ? 0 : -1;
        if (services.ready() && maps.installable()) return 1;
        return -1;
    }

    static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    static String hex(byte[] data) {
        final String alphabet = "0123456789abcdef";
        StringBuilder text = new StringBuilder(data.length * 2);
        for (byte b : data) text.append(alphabet.charAt((b >> 4) & 15)).append(alphabet.charAt(b & 15));
        return text.toString();
    }

    // Alternative upstream variants are accepted only for an existing signed installation.
    boolean matchesInstalled(InputStream input) throws IOException {
        return copyAndCheck(input, null, null, true);
    }

    boolean transfer(InputStream in, OutputStream out, IntConsumer progress) throws IOException {
        return copyAndCheck(in, out, progress, false);
    }

    private boolean copyAndCheck(InputStream in, OutputStream out, IntConsumer progress,
                                 boolean allowInstalledVariant) throws IOException {
        byte[] buffer = new byte[256 * 1024];
        MessageDigest hash = digest();
        long count = 0;
        int previous = -1;
        for (int n; (n = in.read(buffer)) != -1;) {
            count += n;
            if (count > bytes) return false;
            hash.update(buffer, 0, n);
            if (out != null) out.write(buffer, 0, n);
            int percentage = (int) (count * 100 / bytes);
            if (percentage != previous && progress != null) progress.accept(percentage);
            previous = percentage;
        }
        String fingerprint = hex(hash.digest());
        return (count == bytes && sha256.equals(fingerprint))
                || (allowInstalledVariant && installedAlternatives.contains(fingerprint));
    }
}
