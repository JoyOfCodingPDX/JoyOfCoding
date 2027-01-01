package edu.pdx.cs.joy.grader;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

class GitCommitReport {
  private static final ZoneId PACIFIC_TIME_ZONE = ZoneId.of("America/Los_Angeles");

  private GitCommitReport() {
  }

  static Report create(List<GitHistoryReader.GitCommit> commits) {
    Map<String, List<CommitWithPacificTime>> commitsByAuthor = new LinkedHashMap<>();
    for (GitHistoryReader.GitCommit commit : commits) {
      commitsByAuthor
        .computeIfAbsent(commit.authorName(), ignored -> new ArrayList<>())
        .add(new CommitWithPacificTime(commit, toPacificTime(commit)));
    }

    List<AuthorReport> authors = commitsByAuthor.entrySet().stream()
      .map(entry -> new AuthorReport(entry.getKey(), createDays(entry.getValue())))
      .sorted(Comparator.comparing(AuthorReport::authorName, String.CASE_INSENSITIVE_ORDER)
        .thenComparing(AuthorReport::authorName))
      .toList();
    return new Report(authors, commits.size());
  }

  private static List<DayReport> createDays(List<CommitWithPacificTime> commits) {
    return commits.stream()
      .collect(Collectors.groupingBy(
        commit -> commit.pacificTime().toLocalDate(),
        Collectors.toList()))
      .entrySet().stream()
      .sorted(Map.Entry.<LocalDate, List<CommitWithPacificTime>>comparingByKey().reversed())
      .map(entry -> new DayReport(
        entry.getKey(),
        entry.getValue().stream()
          .sorted(Comparator.comparing(CommitWithPacificTime::pacificTime).reversed()
            .thenComparing(commit -> commit.commit().hash()))
          .map(CommitWithPacificTime::commit)
          .toList()))
      .toList();
  }

  private static ZonedDateTime toPacificTime(GitHistoryReader.GitCommit commit) {
    return commit.authorTime().atZoneSameInstant(PACIFIC_TIME_ZONE);
  }

  record Report(List<AuthorReport> authors, int commitCount) {
  }

  record AuthorReport(String authorName, List<DayReport> days) {
  }

  record DayReport(LocalDate date, List<GitHistoryReader.GitCommit> commits) {
  }

  private record CommitWithPacificTime(GitHistoryReader.GitCommit commit, ZonedDateTime pacificTime) {
  }
}
