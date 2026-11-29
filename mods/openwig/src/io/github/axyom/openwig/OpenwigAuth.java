package io.github.axyom.openwig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The access token both servers (MCP on 7779, JSON-RPC on 7778) require. 256 random bits from SecureRandom,
 * kept in {@code token.txt} in the mod's preserved {@code auth} data folder so it survives restarts and updates,
 * readable only by the user. Delete the file and restart Bitwig to get a new one. Until {@link #init} succeeds
 * every token is refused (fail closed). The token itself is never logged.
 */
final class OpenwigAuth {
    static final String FILE = "token.txt";
    private static final Pattern VALID = Pattern.compile("^[A-Za-z0-9_-]{32,128}$");
    private static volatile byte[] expected; // SHA-256 of the token; null until init

    private OpenwigAuth() {}

    /** Loads the token from {@code dir/token.txt}, or creates it there; returns the file's path. */
    static Path init(Path dir) throws IOException {
        Files.createDirectories(dir);
        Path file = dir.resolve(FILE);
        String token = read(file);
        if (token == null) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
            Path temp = dir.resolve(FILE + ".new");
            Files.deleteIfExists(temp);
            try {
                Files.createFile(temp);
            } catch (FileAlreadyExistsException raced) {
                Files.delete(temp);
                Files.createFile(temp);
            }
            ownerOnly(temp);
            Files.writeString(temp, token + "\n", StandardCharsets.US_ASCII, StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        ownerOnly(file);
        expected = sha256(token);
        return file;
    }

    private static String read(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return null;
        String value = Files.readString(file, StandardCharsets.US_ASCII).trim();
        return VALID.matcher(value).matches() ? value : null;
    }

    /** Only the file's owner may read or change it: owner-only ACL on Windows, mode 600 elsewhere. */
    private static void ownerOnly(Path file) throws IOException {
        PosixFileAttributeView posix = Files.getFileAttributeView(file, PosixFileAttributeView.class);
        if (posix != null) {
            posix.setPermissions(PosixFilePermissions.fromString("rw-------"));
            return;
        }
        AclFileAttributeView acl = Files.getFileAttributeView(file, AclFileAttributeView.class);
        if (acl == null) return;
        UserPrincipal owner = acl.getOwner();
        acl.setAcl(List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class)).build()));
    }

    /** True when {@code candidate} is the token. Constant time (compares SHA-256 digests with MessageDigest.isEqual). */
    static boolean matches(String candidate) {
        byte[] want = expected;
        if (want == null || candidate == null || candidate.isEmpty()) return false;
        return MessageDigest.isEqual(want, sha256(candidate));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
