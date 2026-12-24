package models;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * A single entry of a Git tree object.
 *
 * @param mode the file mode as stored in the tree, e.g. {@code 100644} or {@code 40000}
 * @param name the file or directory name
 * @param hash the 40-character hash of the blob, tree or commit it refers to
 */
public record TreeEntry(String mode, String name, String hash) implements Comparable<TreeEntry> {
  public static final String DIRECTORY = "40000";
  public static final String FILE = "100644";
  public static final String EXECUTABLE = "100755";
  public static final String SYMLINK = "120000";
  public static final String SUBMODULE = "160000";

  /** Returns the type of object this entry refers to. */
  public String objectType() {
    return switch (mode) {
      case DIRECTORY -> "tree";
      case SUBMODULE -> "commit";
      default -> "blob";
    };
  }

  /** Formats the entry as {@code git ls-tree} does. */
  public String describe() {
    String paddedMode = "0".repeat(6 - mode.length()) + mode;
    return paddedMode + " " + objectType() + " " + hash + "\t" + name;
  }

  /** Orders entries as Git does: by name bytes, with directories compared as {@code name/}. */
  @Override
  public int compareTo(TreeEntry other) {
    return Arrays.compareUnsigned(sortKey(), other.sortKey());
  }

  private byte[] sortKey() {
    String key = mode.equals(DIRECTORY) ? name + "/" : name;
    return key.getBytes(StandardCharsets.UTF_8);
  }
}
