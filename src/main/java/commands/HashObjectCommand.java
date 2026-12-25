package commands;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import utils.GitObjectUtils;

/**
 * Implements the {@code hash-object} command, which stores a file as a blob object.
 */
public class HashObjectCommand implements GitCommand {

  /**
   * Stores the file named by {@code args[2]} and prints the hash of the blob.
   *
   * @param args command-line arguments: {@code hash-object -w <file>}
   * @throws GitCommandException if the arguments are invalid, or the file cannot be read or stored
   */
  @Override
  public void execute(String[] args) throws GitCommandException {
    if (args.length != 3 || !args[1].equals("-w")) {
      throw new GitCommandException("usage: hash-object -w <file>");
    }
    try {
      byte[] content = Files.readAllBytes(Path.of(args[2]));
      System.out.println(GitObjectUtils.writeObject(new File(".git"), "blob", content));
    } catch (IOException e) {
      throw new GitCommandException("Failed to hash object: " + e, e);
    }
  }
}
