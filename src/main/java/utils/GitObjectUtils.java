package utils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import models.GitObject;
import models.TreeEntry;

/** Reads and writes loose Git objects, and converts between trees and directories. */
public class GitObjectUtils {
  private static final HexFormat HEX = HexFormat.of();
  private static final int HASH_BYTES = 20;

  private GitObjectUtils() {}

  /** Returns a new SHA-1 digest, which every Java platform is required to support. */
  public static MessageDigest sha1() {
    try {
      return MessageDigest.getInstance("SHA-1");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-1 is not available", e);
    }
  }

  public static String bytesToHex(byte[] bytes) {
    return HEX.formatHex(bytes);
  }

  /**
   * Stores an object in the object database, unless it is already there.
   *
   * @param gitDir  the {@code .git} directory
   * @param type    the object type
   * @param content the object content, without a header
   * @return the 40-character hash of the object
   * @throws IOException if the object cannot be written
   */
  public static String writeObject(File gitDir, String type, byte[] content) throws IOException {
    byte[] header = (type + " " + content.length + "\0").getBytes(StandardCharsets.UTF_8);
    MessageDigest digest = sha1();
    digest.update(header);
    String hash = bytesToHex(digest.digest(content));

    Path path = objectPath(gitDir, hash);
    if (Files.exists(path)) {
      return hash;
    }
    Files.createDirectories(path.getParent());
    // Write elsewhere and rename, so a crash cannot leave a partial object behind.
    Path temporary = Files.createTempFile(path.getParent(), "tmp_obj_", null);
    try {
      try (OutputStream out = new DeflaterOutputStream(Files.newOutputStream(temporary))) {
        out.write(header);
        out.write(content);
      }
      Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      Files.deleteIfExists(temporary);
    }
    return hash;
  }

  /**
   * Reads an object from the object database.
   *
   * @param gitDir the {@code .git} directory
   * @param hash   the full 40-character object hash
   * @return the object
   * @throws IOException if the object is missing or malformed
   */
  public static GitObject readObject(File gitDir, String hash) throws IOException {
    if (!hash.matches("[0-9a-f]{40}")) {
      throw new IOException("Not a valid object name: " + hash);
    }
    byte[] raw;
    try (InputStream in = new InflaterInputStream(Files.newInputStream(objectPath(gitDir, hash)))) {
      raw = in.readAllBytes();
    } catch (NoSuchFileException e) {
      throw new IOException("Object not found: " + hash, e);
    }
    int headerEnd = indexOf(raw, (byte) 0, 0);
    int space = indexOf(raw, (byte) ' ', 0);
    if (space > headerEnd) {
      throw new IOException("Malformed object: " + hash);
    }
    String type = new String(raw, 0, space, StandardCharsets.UTF_8);
    return new GitObject(type, Arrays.copyOfRange(raw, headerEnd + 1, raw.length));
  }

  private static byte[] readContent(File gitDir, String hash, String expectedType)
      throws IOException {
    GitObject object = readObject(gitDir, hash);
    if (!object.type().equals(expectedType)) {
      throw new IOException(hash + " is a " + object.type() + ", not a " + expectedType);
    }
    return object.content();
  }

  private static Path objectPath(File gitDir, String hash) {
    return gitDir.toPath().resolve("objects").resolve(hash.substring(0, 2)).resolve(hash.substring(2));
  }

  private static int indexOf(byte[] data, byte value, int from) throws IOException {
    for (int i = from; i < data.length; i++) {
      if (data[i] == value) {
        return i;
      }
    }
    throw new IOException("Malformed object: unexpected end of data");
  }

  /**
   * Decodes the content of a tree object.
   *
   * @param content the tree content, without a header
   * @return the entries, in stored order
   * @throws IOException if the content is malformed
   */
  public static List<TreeEntry> parseTree(byte[] content) throws IOException {
    List<TreeEntry> entries = new ArrayList<>();
    int pos = 0;
    while (pos < content.length) {
      int space = indexOf(content, (byte) ' ', pos);
      int nul = indexOf(content, (byte) 0, space);
      int end = nul + 1 + HASH_BYTES;
      if (end > content.length) {
        throw new IOException("Malformed tree: truncated entry");
      }
      entries.add(new TreeEntry(
          new String(content, pos, space - pos, StandardCharsets.UTF_8),
          new String(content, space + 1, nul - space - 1, StandardCharsets.UTF_8),
          HEX.formatHex(content, nul + 1, end)));
      pos = end;
    }
    return entries;
  }

  /**
   * Stores a directory, recursively, as tree and blob objects.
   *
   * <p>As in Git, {@code .git} is skipped and so are directories with no files in them.
   *
   * @param gitDir    the {@code .git} directory
   * @param directory the directory to store
   * @return the hash of the tree
   * @throws IOException if the directory cannot be read or an object cannot be written
   */
  public static String writeTree(File gitDir, File directory) throws IOException {
    return writeEntries(gitDir, readDirectory(gitDir, directory));
  }

  private static List<TreeEntry> readDirectory(File gitDir, File directory) throws IOException {
    File[] files = directory.listFiles();
    if (files == null) {
      throw new IOException("Cannot read directory: " + directory);
    }
    List<TreeEntry> entries = new ArrayList<>();
    for (File file : files) {
      Path path = file.toPath();
      if (file.getName().equals(".git")) {
        continue;
      }
      if (Files.isSymbolicLink(path)) {
        byte[] target = Files.readSymbolicLink(path).toString().getBytes(StandardCharsets.UTF_8);
        entries.add(new TreeEntry(
            TreeEntry.SYMLINK, file.getName(), writeObject(gitDir, "blob", target)));
      } else if (file.isDirectory()) {
        List<TreeEntry> children = readDirectory(gitDir, file);
        if (!children.isEmpty()) {
          entries.add(new TreeEntry(
              TreeEntry.DIRECTORY, file.getName(), writeEntries(gitDir, children)));
        }
      } else if (file.isFile()) {
        String mode = file.canExecute() ? TreeEntry.EXECUTABLE : TreeEntry.FILE;
        entries.add(new TreeEntry(
            mode, file.getName(), writeObject(gitDir, "blob", Files.readAllBytes(path))));
      }
    }
    return entries;
  }

  private static String writeEntries(File gitDir, List<TreeEntry> entries) throws IOException {
    Collections.sort(entries);
    ByteArrayOutputStream content = new ByteArrayOutputStream();
    for (TreeEntry entry : entries) {
      content.writeBytes(
          (entry.mode() + " " + entry.name() + "\0").getBytes(StandardCharsets.UTF_8));
      content.writeBytes(HEX.parseHex(entry.hash()));
    }
    return writeObject(gitDir, "tree", content.toByteArray());
  }

  /**
   * Writes the files of a commit into an empty working directory.
   *
   * @param workDir   the directory to write into
   * @param gitDir    the {@code .git} directory
   * @param commitSha the commit to check out
   * @throws IOException if an object is missing or a file cannot be written
   */
  public static void checkoutCommit(File workDir, File gitDir, String commitSha)
      throws IOException {
    String commit = new String(readContent(gitDir, commitSha, "commit"), StandardCharsets.UTF_8);
    if (!commit.startsWith("tree ") || commit.length() < 45) {
      throw new IOException("Malformed commit: " + commitSha);
    }
    checkoutTree(workDir.toPath(), gitDir, commit.substring(5, 45));
  }

  private static void checkoutTree(Path directory, File gitDir, String treeSha)
      throws IOException {
    for (TreeEntry entry : parseTree(readContent(gitDir, treeSha, "tree"))) {
      Path path = directory.resolve(checkName(entry.name()));
      // Every case below fails if the path already exists, so a malicious tree
      // cannot use a duplicate entry to write through a symlink it just created.
      switch (entry.mode()) {
        case TreeEntry.DIRECTORY -> {
          Files.createDirectory(path);
          checkoutTree(path, gitDir, entry.hash());
        }
        case TreeEntry.SUBMODULE -> Files.createDirectory(path);
        case TreeEntry.SYMLINK -> {
          byte[] target = readContent(gitDir, entry.hash(), "blob");
          Files.createSymbolicLink(path, Path.of(new String(target, StandardCharsets.UTF_8)));
        }
        default -> {
          Files.write(path, readContent(gitDir, entry.hash(), "blob"),
              StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
          if (entry.mode().equals(TreeEntry.EXECUTABLE) && !path.toFile().setExecutable(true)) {
            throw new IOException("Failed to set executable permission on: " + path);
          }
        }
      }
    }
  }

  /** Rejects names that would let a tree write outside its directory or into {@code .git}. */
  private static String checkName(String name) throws IOException {
    if (name.isEmpty() || name.equals(".") || name.equals("..") || name.equalsIgnoreCase(".git")
        || name.indexOf('/') >= 0 || name.indexOf(File.separatorChar) >= 0) {
      throw new IOException("Unsafe file name in tree: " + name);
    }
    return name;
  }

  /** Deletes a directory and everything in it, without following symlinks. */
  public static void deleteRecursively(Path path) throws IOException {
    if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
      try (var children = Files.newDirectoryStream(path)) {
        for (Path child : children) {
          deleteRecursively(child);
        }
      }
    }
    Files.deleteIfExists(path);
  }
}
