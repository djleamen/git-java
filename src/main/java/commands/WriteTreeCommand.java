package commands;

import java.io.File;
import java.io.IOException;
import utils.GitObjectUtils;

/**
 * Implements the {@code write-tree} command.
 *
 * <p>There is no index, so this stores the whole working directory rather than the
 * staged files that real Git would.
 */
public class WriteTreeCommand implements GitCommand {

  /**
   * Stores the current directory as a tree and prints its hash.
   *
   * @param args command-line arguments; none are used
   * @throws GitCommandException if a file cannot be read or an object cannot be written
   */
  @Override
  public void execute(String[] args) throws GitCommandException {
    try {
      System.out.println(GitObjectUtils.writeTree(new File(".git"), new File(".")));
    } catch (IOException e) {
      throw new GitCommandException("Failed to write tree: " + e.getMessage(), e);
    }
  }
}
