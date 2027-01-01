package edu.pdx.cs.joy.grader;

import com.google.common.annotations.VisibleForTesting;

/**
 * Generates an HTML report of student GitHub commits.
 */
public class GitHubCommitsReport {

  public static void main(String[] args) {
    try {
      parseArguments(args);

    } catch (IllegalArgumentException ex) {
      usage(ex.getMessage());
    }
  }

  @VisibleForTesting
  static Arguments parseArguments(String[] args) {
    if (args.length != 4) {
      throw new IllegalArgumentException(
        "Expected 4 arguments: repositoryDirectory gradeBookXml scheduleJson outputHtml");
    }

    return new Arguments(args[0], args[1], args[2], args[3]);
  }

  record Arguments(String repositoryDirectory, String gradeBookXml, String scheduleJson, String outputHtml) {
  }

  private static void usage(String message) {
    System.err.println("** " + message);
    System.err.println();
    System.err.println("usage: githubCommitsReport repositoryDirectory gradeBookXml scheduleJson outputHtml");
    System.exit(1);
  }
}
