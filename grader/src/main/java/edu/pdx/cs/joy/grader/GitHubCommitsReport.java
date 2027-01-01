package edu.pdx.cs.joy.grader;

import com.google.common.annotations.VisibleForTesting;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Generates an HTML report of student GitHub commits.
 */
public class GitHubCommitsReport {
  private static final ZoneId PACIFIC_TIME_ZONE = ZoneId.of("America/Los_Angeles");
  private static final DateTimeFormatter PACIFIC_DATE_FORMAT =
    DateTimeFormatter.ofPattern("EEE MMMM d, uuuu", Locale.US);
  private static final DateTimeFormatter PACIFIC_TIME_FORMAT =
    DateTimeFormatter.ofPattern("h:mm a", Locale.US);

  public static void main(String[] args) {
    try {
      Arguments arguments = parseArguments(args);
      new GitHubCommitsReport().run(arguments);

    } catch (IOException | InterruptedException | IllegalArgumentException ex) {
      usage(ex.getMessage());
    }
  }

  private void run(Arguments arguments) throws IOException, InterruptedException {
    run(arguments, new GitHistoryReader());
  }

  @VisibleForTesting
  void run(Arguments arguments, GitHistoryReader historyReader) throws IOException, InterruptedException {
    List<GitHistoryReader.GitCommit> commits = historyReader.read(Path.of(arguments.repositoryDirectory()));
    String html = generateHtml(commits);
    Files.writeString(Path.of(arguments.outputHtml()), html, StandardCharsets.UTF_8);
  }

  @VisibleForTesting
  static String generateHtml(List<GitHistoryReader.GitCommit> commits) {
    return generateHtml(GitCommitReport.create(commits));
  }

  @VisibleForTesting
  static String generateHtml(GitCommitReport.Report report) {
    StringWriter stringWriter = new StringWriter();
    PrintWriter writer = new PrintWriter(stringWriter);
    writer.println("<!DOCTYPE html>");
    writer.println("<html>");
    writer.println("  <head>");
    writer.println("    <meta charset=\"UTF-8\">");
    writer.println("    <title>GitHub Commits Report</title>");
    writer.println("  </head>");
    writer.println("  <body>");
    writer.println("    <p>GitHub Commits Report</p>");
    writer.printf("    <p>Read %d commits from the Git repository.</p>%n", report.commitCount());
    for (GitCommitReport.AuthorReport author : report.authors()) {
      writer.printf("    <p>%s</p>%n", escapeHtml(author.authorName()));
      writer.println("    <ul>");
      for (GitCommitReport.DayReport day : author.days()) {
        writer.printf("      <li>%s%n", PACIFIC_DATE_FORMAT.format(day.date()));
        writer.println("        <ul>");
        for (GitHistoryReader.GitCommit commit : day.commits()) {
          String timestamp = commit.authorTime()
            .atZoneSameInstant(PACIFIC_TIME_ZONE)
            .format(PACIFIC_TIME_FORMAT);
          writer.printf("          <li>%s &mdash; %s</li>%n",
            escapeHtml(timestamp),
            escapeHtml(commit.subject()));
        }
        writer.println("        </ul>");
        writer.println("      </li>");
      }
      writer.println("    </ul>");
    }
    writer.println("  </body>");
    writer.println("</html>");
    writer.flush();
    return stringWriter.toString();
  }

  private static String escapeHtml(String text) {
    return text
      .replace("&", "&amp;")
      .replace("<", "&lt;")
      .replace(">", "&gt;")
      .replace("\"", "&quot;")
      .replace("'", "&#39;");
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
