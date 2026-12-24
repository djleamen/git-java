package commands;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import models.RemoteRefs;
import utils.GitObjectUtils;
import utils.NetworkUtils;
import utils.PackfileParser;

/**
 * Implements the {@code clone} command.
 *
 * <p>Clones a remote repository over Git's smart HTTP protocol: discovers its refs,
 * downloads and unpacks a packfile, writes the refs, and checks out the default branch.
 */
public class CloneCommand implements GitCommand {
  private static final String HEADS = "refs/heads/";
  private static final String TAGS = "refs/tags/";

  /**
   * Clones the repository at {@code args[1]} into the new directory {@code args[2]}.
   *
   * @param args command-line arguments: {@code clone <url> <directory>}
   * @throws GitCommandException if any step fails, in which case the directory is removed
   */
  @Override
  public void execute(String[] args) throws GitCommandException {
    if (args.length != 3) {
      throw new GitCommandException("usage: clone <url> <directory>");
    }
    String repoUrl = args[1].endsWith("/") ? args[1].substring(0, args[1].length() - 1) : args[1];
    Path target = Path.of(args[2]);
    if (Files.exists(target)) {
      throw new GitCommandException("destination path already exists: " + target);
    }
    try {
      cloneRepository(repoUrl, target);
    } catch (IOException | IllegalArgumentException e) {
      GitCommandException failure =
          new GitCommandException("clone failed: " + e.getMessage(), e);
      try {
        GitObjectUtils.deleteRecursively(target);
      } catch (IOException cleanupFailure) {
        failure.addSuppressed(cleanupFailure);
      }
      throw failure;
    }
  }

  private void cloneRepository(String repoUrl, Path target) throws IOException {
    RemoteRefs remote = NetworkUtils.discoverRefs(repoUrl);
    String defaultBranch = chooseDefaultBranch(remote);

    // Where each remote ref is stored locally, as in a real clone.
    Map<String, String> localRefs = new TreeMap<>();
    remote.refs().forEach((ref, hash) -> {
      if (ref.startsWith(HEADS)) {
        localRefs.put("refs/remotes/origin/" + ref.substring(HEADS.length()), hash);
      } else if (ref.startsWith(TAGS)) {
        localRefs.put(ref, hash);
      }
    });
    String headCommit = remote.refs().get(defaultBranch);
    localRefs.put(defaultBranch, headCommit);

    byte[] pack =
        NetworkUtils.fetchPackfile(repoUrl, localRefs.values(), remote.capabilities());

    Path gitPath = target.resolve(".git");
    Files.createDirectories(gitPath.resolve("objects"));
    File gitDir = gitPath.toFile();
    PackfileParser.unpackPackfile(pack, gitDir);

    for (Map.Entry<String, String> entry : localRefs.entrySet()) {
      Path refFile = gitPath.resolve(entry.getKey()).normalize();
      if (!refFile.startsWith(gitPath.resolve("refs").normalize())) {
        throw new IOException("Unsafe ref name: " + entry.getKey());
      }
      Files.createDirectories(refFile.getParent());
      writeText(refFile, entry.getValue() + "\n");
    }
    writeText(gitPath.resolve("HEAD"), "ref: " + defaultBranch + "\n");
    writeConfig(gitPath.resolve("config"), repoUrl, defaultBranch.substring(HEADS.length()));

    GitObjectUtils.checkoutCommit(target.toFile(), gitDir, headCommit);
  }

  /** Returns the branch the remote's HEAD points to, or a likely one if it does not say. */
  private static String chooseDefaultBranch(RemoteRefs remote) throws IOException {
    return Stream.concat(
            Stream.of(String.valueOf(remote.headRef()), HEADS + "main", HEADS + "master"),
            remote.refs().keySet().stream())
        .filter(ref -> ref.startsWith(HEADS) && remote.refs().containsKey(ref))
        .findFirst()
        .orElseThrow(() -> new IOException("remote repository has no branches"));
  }

  private static void writeConfig(Path file, String repoUrl, String branch) throws IOException {
    writeText(file, """
        [core]
        \trepositoryformatversion = 0
        \tbare = false
        [remote "origin"]
        \turl = "%s"
        \tfetch = +refs/heads/*:refs/remotes/origin/*
        [branch "%s"]
        \tremote = origin
        \tmerge = refs/heads/%s
        """.formatted(escape(repoUrl), escape(branch), branch));
  }

  private static String escape(String value) {
    return value.replace("\\", "\\\\").replace("\"", "\\\"");
  }

  private static void writeText(Path file, String text) throws IOException {
    Files.write(file, text.getBytes(StandardCharsets.UTF_8));
  }
}
