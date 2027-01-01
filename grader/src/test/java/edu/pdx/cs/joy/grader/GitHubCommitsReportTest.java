package edu.pdx.cs.joy.grader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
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
    assertThat(html, containsString("2026-07-29 14:30:00 PDT"));
    assertThat(html, containsString("Added &lt;thing&gt;"));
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
}
