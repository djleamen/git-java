package models;

/** A Git object as stored in the object database. */
public final class GitObject {
  private final String type;
  private final byte[] content;

  /**
   * Creates an object.
   *
   * @param type    one of {@code blob}, {@code tree}, {@code commit} or {@code tag}
   * @param content the raw object content, without the {@code "<type> <size>\0"} header
   */
  public GitObject(String type, byte[] content) {
    this.type = type;
    this.content = content;
  }

  public String type() {
    return type;
  }

  public byte[] content() {
    return content;
  }
}
