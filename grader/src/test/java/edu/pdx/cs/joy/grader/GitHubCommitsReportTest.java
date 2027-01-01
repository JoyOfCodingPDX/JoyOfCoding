package edu.pdx.cs.joy.grader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;

import static java.time.LocalDate.*;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class GitHubCommitsReportTest {

  @Test
  void parsesTheFourInputArguments() {
    GitHubCommitsReport.Arguments arguments = GitHubCommitsReport.parseArguments(
      new String[] { "repository", "gradebook.xml", "schedule.json", "report.html" });

    assertThat(arguments.repositoryDirectory(), equalTo("repository"));
    assertThat(arguments.gradeBookXml(), equalTo("gradebook.xml"));
    assertThat(arguments.scheduleJson(), equalTo("schedule.json"));
    assertThat(arguments.outputHtml(), equalTo("report.html"));
  }

  @Test
  void rejectsMissingArguments() {
    IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
      () -> GitHubCommitsReport.parseArguments(new String[] { "repository", "gradebook.xml", "schedule.json" }));

    assertThat(exception.getMessage(),
      equalTo("Expected 4 arguments: repositoryDirectory gradeBookXml scheduleJson outputHtml"));
  }

  @Test
  void rejectsExtraArguments() {
    assertThrows(IllegalArgumentException.class,
      () -> GitHubCommitsReport.parseArguments(
        new String[] { "repository", "gradebook.xml", "schedule.json", "report.html", "extra" }));
  }

  @Test
  void graderToolsDispatchesToTheReportCommand() {
    assertThat(GraderTools.getToolClass("githubCommitsReport"), equalTo(GitHubCommitsReport.class));
  }

  @Test
  void writesRawCommitRecordsToHtml(@TempDir Path tempDir) throws IOException, InterruptedException {
    Path repository = Files.createDirectory(tempDir.resolve("repository"));
    Path output = tempDir.resolve("report.html");
    String gitOutput = "hash\u0000parent\u0000Alice Student\u00002026-07-29T21:30:00Z\u0000Added <thing>\n";
    GitHistoryReader reader = new GitHistoryReader((directory, arguments) -> gitOutput);

    new GitHubCommitsReport().run(
      new GitHubCommitsReport.Arguments(repository.toString(), "gradebook.xml", "schedule.json", output.toString()),
      reader
    );

    String html = Files.readString(output);
    assertThat(html, containsString("Read 1 commits from the Git repository."));
    assertThat(html, containsString("Alice Student"));
    assertThat(html, containsString("<p>Alice Student</p>"));
    assertThat(html, containsString("<li>2026-07-29"));
    assertThat(html, containsString("2026-07-29 14:30:00 PDT"));
    assertThat(html, containsString("Added &lt;thing&gt;"));
    assertThat(html, not(containsString("<h1>")));
    assertThat(html, not(containsString("<h2>")));
    assertThat(html, not(containsString("<h3>")));
  }

  @Test
  void groupsAuthorsAndDatesAndSortsNewestFirst() {
    List<GitHistoryReader.GitCommit> commits = List.of(
      commit("older-alice", "Alice", "2026-07-28T20:00:00Z", "Older Alice"),
      commit("newer-alice", "Alice", "2026-07-29T20:00:00Z", "Newer Alice"),
      commit("bob", "Bob", "2026-07-30T20:00:00Z", "Bob commit"),
      commit("same-day-alice", "Alice", "2026-07-29T21:00:00Z", "Same day Alice")
    );

    GitCommitReport.Report report = GitCommitReport.create(commits);

    assertThat(report.commitCount(), equalTo(4));
    assertThat(report.authors().stream().map(GitCommitReport.AuthorReport::authorName).toList(),
      equalTo(List.of("Alice", "Bob")));
    assertThat(report.authors().get(0).days().stream()
      .map(GitCommitReport.DayReport::date).toList(),
      equalTo(List.of(of(2026, 7, 29), of(2026, 7, 28))));
    assertThat(report.authors().get(0).days().get(0).commits().stream()
      .map(GitHistoryReader.GitCommit::subject).toList(),
      equalTo(List.of("Same day Alice", "Newer Alice")));
  }

  @Test
  void preservesDuplicateCommitMessages() {
    List<GitHistoryReader.GitCommit> commits = List.of(
      commit("first", "Alice", "2026-07-29T20:00:00Z", "Same message"),
      commit("second", "Alice", "2026-07-29T21:00:00Z", "Same message")
    );

    GitCommitReport.DayReport day = GitCommitReport.create(commits).authors().get(0).days().get(0);

    assertThat(day.commits().stream().map(GitHistoryReader.GitCommit::subject).toList(),
      equalTo(List.of("Same message", "Same message")));
  }

  @Test
  void createsAnEmptyReport() {
    GitCommitReport.Report report = GitCommitReport.create(List.of());

    assertThat(report.commitCount(), equalTo(0));
    assertThat(report.authors(), hasSize(0));
    assertThat(GitHubCommitsReport.generateHtml(report), containsString("Read 0 commits from the Git repository."));
  }

  @Test
  void parsesGitOutputAndExcludesMergesAndInstructorCommits() {
    String output = """
      student-hash\u0000parent\u0000Alice Student\u00002026-07-29T21:30:00Z\u0000Student commit
      merge-hash\u0000parent-one parent-two\u0000Another Student\u00002026-07-29T21:31:00Z\u0000Merge commit
      instructor-hash\u0000parent\u0000David Whitlock\u00002026-07-29T21:32:00Z\u0000Instructor commit
      """;

    List<GitHistoryReader.GitCommit> commits = GitHistoryReader.parse(output);

    assertThat(commits.size(), equalTo(1));
    GitHistoryReader.GitCommit commit = commits.get(0);
    assertThat(commit.authorName(), equalTo("Alice Student"));
    assertThat(commit.authorTime(), equalTo(OffsetDateTime.parse("2026-07-29T21:30:00Z")));
    assertThat(commit.subject(), equalTo("Student commit"));
    assertThat(commit.parentCount(), equalTo(1));
  }

  private static GitHistoryReader.GitCommit commit(String hash, String author, String timestamp, String subject) {
    return new GitHistoryReader.GitCommit(
      hash,
      author,
      OffsetDateTime.parse(timestamp),
      subject,
      1
    );
  }
}
