package commands;

import java.io.File;
import java.io.IOException;
import models.GitObject;
import models.TreeEntry;
import utils.GitObjectUtils;

/**
 * Implements the {@code cat-file} command.
 *
 * <p>Prints the content of an object: trees as a listing, everything else as raw bytes.
 */
public class CatFileCommand implements GitCommand {

  /**
   * Prints the object named by {@code args[2]}.
   *
   * @param args command-line arguments: {@code cat-file -p <hash>}
   * @throws GitCommandException if the arguments are invalid or the object cannot be read
   */
  @Override
  public void execute(String[] args) throws GitCommandException {
    if (args.length != 3 || !args[1].equals("-p")) {
      throw new GitCommandException("usage: cat-file -p <hash>");
    }
    try {
      GitObject object = GitObjectUtils.readObject(new File(".git"), args[2]);
      if (object.type().equals("tree")) {
        for (TreeEntry entry : GitObjectUtils.parseTree(object.content())) {
          System.out.println(entry.describe());
        }
      } else {
        System.out.write(object.content());
        System.out.flush();
      }
    } catch (IOException e) {
      throw new GitCommandException(e.getMessage(), e);
    }
  }
}
