package utils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import models.PackObject;

/** Unpacks a packfile into loose objects. */
public class PackfileParser {
  private static final int SIGNATURE = 0x5041434B; // "PACK"
  private static final int HEADER_BYTES = 12;
  private static final int HASH_BYTES = 20;
  private static final int OFS_DELTA = 6;
  private static final int REF_DELTA = 7;

  private final byte[] pack;
  private final int end;
  private int pos = HEADER_BYTES;

  private PackfileParser(byte[] pack) {
    this.pack = pack;
    this.end = pack.length - HASH_BYTES;
  }

  /**
   * Writes every object of a packfile to the object database.
   *
   * @param pack   the complete packfile
   * @param gitDir the {@code .git} directory
   * @throws IOException if the pack is corrupt or refers to an object it does not contain
   */
  public static void unpackPackfile(byte[] pack, File gitDir) throws IOException {
    if (pack.length < HEADER_BYTES + HASH_BYTES) {
      throw new IOException("Invalid packfile: too short (" + pack.length + " bytes)");
    }
    ByteBuffer header = ByteBuffer.wrap(pack);
    if (header.getInt() != SIGNATURE) {
      throw new IOException("Invalid packfile: bad signature");
    }
    int version = header.getInt();
    if (version != 2 && version != 3) {
      throw new IOException("Unsupported packfile version: " + version);
    }
    int objectCount = header.getInt();

    MessageDigest digest = GitObjectUtils.sha1();
    digest.update(pack, 0, pack.length - HASH_BYTES);
    byte[] checksum = Arrays.copyOfRange(pack, pack.length - HASH_BYTES, pack.length);
    if (!Arrays.equals(digest.digest(), checksum)) {
      throw new IOException("Invalid packfile: checksum mismatch");
    }

    PackfileParser parser = new PackfileParser(pack);
    List<PackObject> objects = new ArrayList<>();
    try {
      for (int i = 0; i < objectCount; i++) {
        objects.add(parser.readObject());
      }
    } catch (IndexOutOfBoundsException e) {
      throw new IOException("Invalid packfile: unexpected end of data", e);
    }
    writeObjects(objects, gitDir);
  }

  /** Writes whole objects, then repeatedly those deltas whose base has become available. */
  private static void writeObjects(List<PackObject> objects, File gitDir) throws IOException {
    Map<Integer, PackObject> byOffset = new HashMap<>();
    Map<String, PackObject> byHash = new HashMap<>();
    List<PackObject> pending = objects;
    while (!pending.isEmpty()) {
      List<PackObject> waiting = new ArrayList<>();
      for (PackObject object : pending) {
        if (!object.isResolved()) {
          PackObject base = object.getBaseHash() != null
              ? byHash.get(object.getBaseHash())
              : byOffset.get(object.getBaseOffset());
          if (base == null) {
            waiting.add(object);
            continue;
          }
          object.resolve(base.getType(), applyDelta(base.getData(), object.getData()));
        }
        byOffset.put(object.getOffset(), object);
        byHash.put(GitObjectUtils.writeObject(gitDir, object.getType(), object.getData()), object);
      }
      if (waiting.size() == pending.size()) {
        throw new IOException("Invalid packfile: " + waiting.size() + " deltas have no base");
      }
      pending = waiting;
    }
  }

  private PackObject readObject() throws IOException {
    int offset = pos;
    int b = nextByte();
    int type = (b >> 4) & 0x07;
    long size = b & 0x0F;
    for (int shift = 4; (b & 0x80) != 0; shift += 7) {
      b = nextByte();
      size |= (long) (b & 0x7F) << shift;
    }

    switch (type) {
      case OFS_DELTA -> {
        b = nextByte();
        int distance = b & 0x7F;
        while ((b & 0x80) != 0) {
          b = nextByte();
          distance = ((distance + 1) << 7) | (b & 0x7F);
        }
        return PackObject.offsetDelta(offset, offset - distance, inflate(size));
      }
      case REF_DELTA -> {
        byte[] baseHash = Arrays.copyOfRange(pack, pos, pos + HASH_BYTES);
        pos += HASH_BYTES;
        return PackObject.refDelta(offset, GitObjectUtils.bytesToHex(baseHash), inflate(size));
      }
      default -> {
        String typeName = switch (type) {
          case 1 -> "commit";
          case 2 -> "tree";
          case 3 -> "blob";
          case 4 -> "tag";
          default -> throw new IOException("Unknown object type: " + type);
        };
        return PackObject.whole(offset, typeName, inflate(size));
      }
    }
  }

  private int nextByte() {
    return pack[pos++] & 0xFF;
  }

  /** Decompresses the zlib stream at the current position and moves past it. */
  private byte[] inflate(long expectedSize) throws IOException {
    Inflater inflater = new Inflater();
    try {
      inflater.setInput(pack, pos, end - pos);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      byte[] buffer = new byte[8192];
      while (!inflater.finished()) {
        int count = inflater.inflate(buffer);
        if (count == 0 && !inflater.finished()) {
          throw new IOException("Invalid packfile: truncated object at offset " + pos);
        }
        out.write(buffer, 0, count);
      }
      if (out.size() != expectedSize) {
        throw new IOException("Invalid packfile: wrong object size at offset " + pos);
      }
      pos += (int) inflater.getBytesRead();
      return out.toByteArray();
    } catch (DataFormatException e) {
      throw new IOException("Invalid packfile: corrupt object at offset " + pos, e);
    } finally {
      inflater.end();
    }
  }

  /**
   * Rebuilds an object from its base.
   *
   * <p>A delta holds the sizes of the base and the result, then instructions that either
   * copy a range of the base or insert literal bytes.
   */
  private static byte[] applyDelta(byte[] base, byte[] deltaBytes) throws IOException {
    try {
      ByteBuffer delta = ByteBuffer.wrap(deltaBytes);
      if (readSize(delta) != base.length) {
        throw new IOException("Invalid delta: base has the wrong size");
      }
      ByteBuffer result = ByteBuffer.allocate(Math.toIntExact(readSize(delta)));
      while (delta.hasRemaining()) {
        int command = delta.get() & 0xFF;
        if ((command & 0x80) != 0) {
          int offset = readCopyArgument(delta, command, 4);
          int size = readCopyArgument(delta, command >> 4, 3);
          result.put(base, offset, size == 0 ? 0x10000 : size);
        } else if (command != 0) {
          result.put(deltaBytes, delta.position(), command);
          delta.position(delta.position() + command);
        } else {
          throw new IOException("Invalid delta: reserved instruction");
        }
      }
      if (result.hasRemaining()) {
        throw new IOException("Invalid delta: result has the wrong size");
      }
      return result.array();
    } catch (IndexOutOfBoundsException | IllegalArgumentException | ArithmeticException
        | java.nio.BufferUnderflowException | java.nio.BufferOverflowException e) {
      throw new IOException("Invalid delta: instruction out of range", e);
    }
  }

  /** Reads a little-endian value of which only the bytes flagged in {@code flags} are present. */
  private static int readCopyArgument(ByteBuffer delta, int flags, int byteCount) {
    int value = 0;
    for (int i = 0; i < byteCount; i++) {
      if ((flags & (1 << i)) != 0) {
        value |= (delta.get() & 0xFF) << (8 * i);
      }
    }
    return value;
  }

  /** Reads a little-endian base-128 integer. */
  private static long readSize(ByteBuffer delta) {
    long value = 0;
    int shift = 0;
    int b;
    do {
      b = delta.get();
      value |= (long) (b & 0x7F) << shift;
      shift += 7;
    } while ((b & 0x80) != 0);
    return value;
  }
}
