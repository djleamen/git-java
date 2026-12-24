package commands;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import utils.GitObjectUtils;

/**
 * Implements the {@code commit-tree} command, which creates a commit object from a tree.
 *
 * <p>The author and committer come from {@code GIT_AUTHOR_NAME}, {@code GIT_AUTHOR_EMAIL},
 * {@code GIT_COMMITTER_NAME} and {@code GIT_COMMITTER_EMAIL}. Git configuration files are
 * not read, so without those variables the operating system's user name is used.
 */
public class CommitTreeCommand implements GitCommand {
  private static final String USAGE =
      "usage: commit-tree <tree_sha> [-p <parent_sha>]... -m <message>";

  /**
   * Creates a commit and prints its hash.
   *
   * @param args command-line arguments, as described by {@link #USAGE}
   * @throws GitCommandException if the arguments are invalid or the commit cannot be written
   */
  @Override
  public void execute(String[] args) throws GitCommandException {
    if (args.length < 4 || args.length % 2 != 0) {
      throw new GitCommandException(USAGE);
    }
    List<String> parents = new ArrayList<>();
    List<String> paragraphs = new ArrayList<>();
    for (int i = 2; i < args.length; i += 2) {
      switch (args[i]) {
        case "-p" -> parents.add(args[i + 1]);
        case "-m" -> paragraphs.add(args[i + 1]);
        default -> throw new GitCommandException(USAGE);
      }
    }
    if (paragraphs.isEmpty()) {
      throw new GitCommandException(USAGE);
    }

    File gitDir = new File(".git");
    try {
      requireType(gitDir, args[1], "tree");
      StringBuilder content = new StringBuilder("tree " + args[1] + "\n");
      for (String parent : parents) {
        requireType(gitDir, parent, "commit");
        content.append("parent ").append(parent).append('\n');
      }
      OffsetDateTime now = OffsetDateTime.now();
      content.append("author ").append(identity("AUTHOR", now)).append('\n');
      content.append("committer ").append(identity("COMMITTER", now)).append("\n\n");
      content.append(String.join("\n\n", paragraphs)).append('\n');

      byte[] bytes = content.toString().getBytes(StandardCharsets.UTF_8);
      System.out.println(GitObjectUtils.writeObject(gitDir, "commit", bytes));
    } catch (IOException e) {
      throw new GitCommandException("Failed to write commit: " + e.getMessage(), e);
    }
  }

  private static void requireType(File gitDir, String hash, String type)
      throws IOException, GitCommandException {
    if (!GitObjectUtils.readObject(gitDir, hash).type().equals(type)) {
      throw new GitCommandException("not a valid " + type + ": " + hash);
    }
  }

  private static String identity(String role, OffsetDateTime when) {
    String user = System.getProperty("user.name");
    String name = System.getenv().getOrDefault("GIT_" + role + "_NAME", user);
    String email = System.getenv().getOrDefault("GIT_" + role + "_EMAIL", user + "@localhost");
    return "%s <%s> %d %s".formatted(
        clean(name), clean(email), when.toEpochSecond(),
        when.format(DateTimeFormatter.ofPattern("xx")));
  }

  /** Removes the characters that delimit an identity line, as Git does. */
  private static String clean(String value) {
    return value.replaceAll("[<>\n]", "");
  }
}
