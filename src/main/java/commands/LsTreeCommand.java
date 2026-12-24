package commands;

import java.io.File;
import java.io.IOException;
import models.GitObject;
import models.TreeEntry;
import utils.GitObjectUtils;

/**
 * Implements the {@code ls-tree} command, which lists the entries of a tree object.
 */
public class LsTreeCommand implements GitCommand {

  /**
   * Lists a tree, with only the names if {@code --name-only} is given.
   *
   * @param args command-line arguments: {@code ls-tree [--name-only] <tree_sha>}
   * @throws GitCommandException if the arguments are invalid or the tree cannot be read
   */
  @Override
  public void execute(String[] args) throws GitCommandException {
    boolean nameOnly = args.length == 3 && args[1].equals("--name-only");
    if (!nameOnly && args.length != 2) {
      throw new GitCommandException("usage: ls-tree [--name-only] <tree_sha>");
    }
    String hash = args[args.length - 1];
    try {
      GitObject object = GitObjectUtils.readObject(new File(".git"), hash);
      if (!object.type().equals("tree")) {
        throw new GitCommandException("not a tree object: " + hash);
      }
      for (TreeEntry entry : GitObjectUtils.parseTree(object.content())) {
        System.out.println(nameOnly ? entry.name() : entry.describe());
      }
    } catch (IOException e) {
      throw new GitCommandException(e.getMessage(), e);
    }
  }
}
