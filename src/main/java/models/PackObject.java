package models;

/**
 * One entry of a packfile.
 *
 * <p>A delta entry starts out holding delta instructions and no type. Resolving it
 * against its base replaces both with those of the reconstructed object.
 */
public class PackObject {
  private final int offset;
  private final int baseOffset;
  private final String baseHash;
  private String type;
  private byte[] data;

  private PackObject(int offset, String type, byte[] data, int baseOffset, String baseHash) {
    this.offset = offset;
    this.type = type;
    this.data = data;
    this.baseOffset = baseOffset;
    this.baseHash = baseHash;
  }

  /** Creates an entry that stores a complete object. */
  public static PackObject whole(int offset, String type, byte[] data) {
    return new PackObject(offset, type, data, -1, null);
  }

  /** Creates a delta whose base is the entry at {@code baseOffset} in the same pack. */
  public static PackObject offsetDelta(int offset, int baseOffset, byte[] delta) {
    return new PackObject(offset, null, delta, baseOffset, null);
  }

  /** Creates a delta whose base is the object named {@code baseHash}. */
  public static PackObject refDelta(int offset, String baseHash, byte[] delta) {
    return new PackObject(offset, null, delta, -1, baseHash);
  }

  /** Turns a delta into the object it describes. */
  public void resolve(String resolvedType, byte[] resolvedData) {
    this.type = resolvedType;
    this.data = resolvedData;
  }

  public boolean isResolved() {
    return type != null;
  }

  public int getOffset() {
    return offset;
  }

  public String getType() {
    return type;
  }

  public byte[] getData() {
    return data;
  }

  /** Returns the pack offset of the base object, or -1 if the base is named by hash. */
  public int getBaseOffset() {
    return baseOffset;
  }

  public String getBaseHash() {
    return baseHash;
  }
}
