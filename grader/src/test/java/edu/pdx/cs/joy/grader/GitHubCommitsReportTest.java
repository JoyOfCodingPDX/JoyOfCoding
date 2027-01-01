package edu.pdx.cs.joy.grader;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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
    assertDoesNotThrow(() -> GraderTools.main(new String[] {
      "githubCommitsReport", "repository", "gradebook.xml", "schedule.json", "report.html"
    }));
  }
}
