import commands.*;

/**
 * Entry point for this Git implementation.
 *
 * <p>Parses the first command-line argument to select a {@link commands.GitCommand}
 * implementation and delegates execution to it. Supported sub-commands: {@code init},
 * {@code cat-file}, {@code hash-object}, {@code ls-tree}, {@code write-tree},
 * {@code commit-tree}, {@code clone}.
 */
public class Main {
  /**
   * Dispatches the git sub-command specified as the first command-line argument.
   *
   * @param args command-line arguments where {@code args[0]} is the git sub-command and
   *             any subsequent elements are command-specific options and operands.
   *             The process exits with status 1 if the command fails.
   */
  public static void main(String[] args) {
    try {
      if (args.length == 0) {
        throw new GitCommandException("usage: <command> [args...]");
      }
      createCommand(args[0]).execute(args);
    } catch (GitCommandException e) {
      System.err.println("fatal: " + e.getMessage());
      System.exit(1);
    }
  }

  private static GitCommand createCommand(String name) throws GitCommandException {
    return switch (name) {
      case "init" -> new InitCommand();
      case "cat-file" -> new CatFileCommand();
      case "hash-object" -> new HashObjectCommand();
      case "ls-tree" -> new LsTreeCommand();
      case "write-tree" -> new WriteTreeCommand();
      case "commit-tree" -> new CommitTreeCommand();
      case "clone" -> new CloneCommand();
      default -> throw new GitCommandException("unknown command: " + name);
    };
  }
}
