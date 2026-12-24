package utils;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import models.RemoteRefs;

/** A client for the parts of Git's smart HTTP protocol (version 0) that a clone needs. */
public class NetworkUtils {
  private static final String USER_AGENT = "git/2.0 (git-java)";
  private static final String SYMREF_HEAD = "symref=HEAD:";
  private static final int CONNECT_TIMEOUT_MS = 30_000;

  private NetworkUtils() {}

  /**
   * Fetches the list of refs from a remote repository.
   *
   * @param repoUrl the repository URL
   * @return the advertised refs and capabilities
   * @throws IOException if the request fails or the reply is malformed
   */
  public static RemoteRefs discoverRefs(String repoUrl) throws IOException {
    HttpURLConnection conn = open(repoUrl + "/info/refs?service=git-upload-pack");
    checkOk(conn);

    Map<String, String> refs = new LinkedHashMap<>();
    Set<String> capabilities = new LinkedHashSet<>();
    try (InputStream in = conn.getInputStream()) {
      byte[] first = readPktLine(in);
      if (first == null || !text(first).startsWith("# service=git-upload-pack")) {
        throw new IOException("Not a smart HTTP Git server: " + repoUrl);
      }
      readPktLine(in); // flush packet that ends the service header

      byte[] packet;
      while ((packet = readPktLine(in)) != null) {
        // "<hash> <ref>", and on the first line "\0<capabilities>"
        String[] halves = text(packet).split("\0", 2);
        if (halves.length == 2) {
          capabilities.addAll(Set.of(halves[1].trim().split(" +")));
        }
        String[] parts = halves[0].trim().split(" ", 2);
        if (parts.length != 2) {
          throw new IOException("Malformed ref advertisement: " + halves[0]);
        }
        // "<tag>^{}" lines give the commit a tag points to; they are not refs.
        if (!parts[1].endsWith("^{}")) {
          refs.put(parts[1], parts[0]);
        }
      }
    }
    String headRef = capabilities.stream()
        .filter(c -> c.startsWith(SYMREF_HEAD))
        .map(c -> c.substring(SYMREF_HEAD.length()))
        .findFirst().orElse(null);
    return new RemoteRefs(refs, headRef, capabilities);
  }

  /**
   * Downloads a packfile with the given objects and everything reachable from them.
   *
   * @param repoUrl      the repository URL
   * @param wants        hashes of the objects to fetch; must not be empty
   * @param capabilities the capabilities the server advertised
   * @return the packfile
   * @throws IOException if the request fails or the server reports an error
   */
  public static byte[] fetchPackfile(
      String repoUrl, Collection<String> wants, Set<String> capabilities) throws IOException {
    String requested = Stream.of("side-band-64k", "ofs-delta")
        .filter(capabilities::contains)
        .collect(Collectors.joining(" "));

    ByteArrayOutputStream request = new ByteArrayOutputStream();
    String suffix = " " + requested;
    for (String want : new LinkedHashSet<>(wants)) {
      writePktLine(request, "want " + want + suffix + "\n");
      suffix = ""; // capabilities go on the first line only
    }
    writePktLine(request, null);
    writePktLine(request, "done\n");

    HttpURLConnection conn = open(repoUrl + "/git-upload-pack");
    conn.setRequestMethod("POST");
    conn.setDoOutput(true);
    conn.setRequestProperty("Content-Type", "application/x-git-upload-pack-request");
    try (OutputStream out = conn.getOutputStream()) {
      request.writeTo(out);
    }
    checkOk(conn);

    try (InputStream in = conn.getInputStream()) {
      byte[] reply = readPktLine(in);
      if (reply == null || !text(reply).startsWith("NAK")) {
        throw new IOException("Remote error: " + (reply == null ? "empty reply" : text(reply).trim()));
      }
      return requested.contains("side-band-64k") ? readSideBand(in) : in.readAllBytes();
    }
  }

  /** Extracts the packfile from a side-band stream, which interleaves it with messages. */
  private static byte[] readSideBand(InputStream in) throws IOException {
    ByteArrayOutputStream pack = new ByteArrayOutputStream();
    byte[] packet;
    while ((packet = readPktLine(in)) != null) {
      if (packet.length == 0) {
        continue;
      }
      switch (packet[0]) {
        case 1 -> pack.write(packet, 1, packet.length - 1);
        case 2 -> {
          // Progress messages, which are not shown.
        }
        case 3 -> throw new IOException("Remote error: " + text(packet).substring(1).trim());
        default -> throw new IOException("Unknown side-band channel: " + packet[0]);
      }
    }
    return pack.toByteArray();
  }

  private static HttpURLConnection open(String url) throws IOException {
    HttpURLConnection conn = (HttpURLConnection) URI.create(url).toURL().openConnection();
    conn.setRequestProperty("User-Agent", USER_AGENT);
    conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
    return conn;
  }

  private static void checkOk(HttpURLConnection conn) throws IOException {
    int status = conn.getResponseCode();
    if (status != HttpURLConnection.HTTP_OK) {
      throw new IOException("HTTP " + status + " from " + conn.getURL());
    }
  }

  /** Writes one pkt-line, or a flush packet if {@code line} is {@code null}. */
  private static void writePktLine(ByteArrayOutputStream out, String line) {
    if (line == null) {
      out.writeBytes("0000".getBytes(StandardCharsets.UTF_8));
      return;
    }
    byte[] payload = line.getBytes(StandardCharsets.UTF_8);
    out.writeBytes("%04x".formatted(payload.length + 4).getBytes(StandardCharsets.UTF_8));
    out.writeBytes(payload);
  }

  /** Reads one pkt-line payload, or returns {@code null} for a flush packet. */
  private static byte[] readPktLine(InputStream in) throws IOException {
    String prefix = text(in.readNBytes(4));
    if (!prefix.matches("[0-9a-fA-F]{4}")) {
      throw new IOException("Malformed pkt-line length: '" + prefix + "'");
    }
    int length = Integer.parseInt(prefix, 16);
    if (length == 0) {
      return null;
    }
    if (length < 4) {
      throw new IOException("Unexpected special packet: " + prefix);
    }
    byte[] payload = in.readNBytes(length - 4);
    if (payload.length != length - 4) {
      throw new EOFException("Connection closed in the middle of a packet");
    }
    return payload;
  }

  private static String text(byte[] bytes) {
    return new String(bytes, StandardCharsets.UTF_8);
  }
}
