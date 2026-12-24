package models;

/**
 * A Git object as stored in the object database.
 *
 * @param type    one of {@code blob}, {@code tree}, {@code commit} or {@code tag}
 * @param content the raw object content, without the {@code "<type> <size>\0"} header
 */
public record GitObject(String type, byte[] content) {}
