package edu.pdx.cs.joy.grader;

import com.google.common.annotations.VisibleForTesting;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

class GitHistoryReader {
  private static final List<String> GIT_LOG_ARGUMENTS = List.of(
    "log",
    "HEAD",
    "--format=%H%x00%P%x00%an%x00%aI%x00%s"
  );

  private final GitCommandRunner commandRunner;

  GitHistoryReader() {
    this(new ProcessGitCommandRunner());
  }

  @VisibleForTesting
  GitHistoryReader(GitCommandRunner commandRunner) {
    this.commandRunner = commandRunner;
  }

  List<GitCommit> read(Path repositoryDirectory) throws IOException, InterruptedException {
    if (!Files.isDirectory(repositoryDirectory)) {
      throw new IllegalArgumentException("Git repository directory does not exist: " + repositoryDirectory);
    }

    return parse(commandRunner.run(repositoryDirectory, GIT_LOG_ARGUMENTS));
  }

  @VisibleForTesting
  static List<GitCommit> parse(String output) {
    List<GitCommit> commits = new ArrayList<>();
    for (String line : output.lines().toList()) {
      if (line.isEmpty()) {
        continue;
      }

      String[] fields = line.split("\u0000", -1);
      if (fields.length != 5) {
        throw new IllegalArgumentException("Malformed Git log record: " + line);
      }

      int parentCount = countParents(fields[1]);
      if (parentCount > 1 || isInstructor(fields[2])) {
        continue;
      }

      commits.add(new GitCommit(
        fields[0],
        fields[2],
        parseAuthorTime(fields[3], line),
        fields[4],
        parentCount
      ));
    }
    return commits;
  }

  private static int countParents(String parents) {
    String trimmed = parents.trim();
    return trimmed.isEmpty() ? 0 : trimmed.split("\\s+").length;
  }

  private static boolean isInstructor(String authorName) {
    return authorName.trim().equalsIgnoreCase("David Whitlock");
  }

  private static OffsetDateTime parseAuthorTime(String value, String record) {
    try {
      return OffsetDateTime.parse(value);
    } catch (DateTimeParseException ex) {
      throw new IllegalArgumentException("Malformed Git author timestamp in record: " + record, ex);
    }
  }

  record GitCommit(String hash, String authorName, OffsetDateTime authorTime, String subject, int parentCount) {
  }

  @FunctionalInterface
  interface GitCommandRunner {
    String run(Path repositoryDirectory, List<String> arguments) throws IOException, InterruptedException;
  }

  private static class ProcessGitCommandRunner implements GitCommandRunner {
    @Override
    public String run(Path repositoryDirectory, List<String> arguments) throws IOException, InterruptedException {
      List<String> command = new ArrayList<>();
      command.add("git");
      command.addAll(arguments);

      Process process = new ProcessBuilder(command)
        .directory(repositoryDirectory.toFile())
        .redirectErrorStream(true)
        .start();
      String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      int exitCode = process.waitFor();
      if (exitCode != 0) {
        throw new IOException("Git command failed in " + repositoryDirectory + ": " + output.trim());
      }
      return output;
    }
  }
}
