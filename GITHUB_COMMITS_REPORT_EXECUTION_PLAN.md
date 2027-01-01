# GitHub Commits Report Execution Plan

## Purpose

Implement issue [#246](https://github.com/DavidWhitlock/PortlandStateJavaPrivate/issues/246)
as a new `grader` command that produces an instructor-facing HTML report of
student commits made during pair and mob programming work.

The report is evidence only. It must not determine whether a student met a
minimum commit count or calculate a grade.

## Command-line contract

Register a new `GraderTools` subcommand named `githubCommitsReport`.

The command receives four positional arguments:

```text
grader githubCommitsReport <repository-directory> <gradebook-xml> <schedule-json> <output-html>
```

Arguments:

1. A local checkout of the GitHub repository. No GitHub API interaction is
   required.
2. A gradebook XML file containing student names and GitHub usernames.
3. A term schedule JSON file, such as
   `PortlandStateWebsite/js/schedule-summer2026.json`.
4. The output HTML file to create or replace.

The command analyzes commits reachable from the checkout's current `HEAD`.
It must fail with a clear nonzero error for invalid or missing inputs, a
non-Git directory, invalid schedule data, or an unwritable output. It must
not write partial output. An existing output file may be replaced only after
successful analysis.

## Input processing

### Gradebook

Load the existing gradebook XML using the repository's gradebook parser.
Use each student's display name and `<github-user-name>` value.

Match a Git author name to a gradebook GitHub username using case-insensitive,
trimmed exact matching. Student commits with unmatched authors must not appear
in student sections. The report must begin with a diagnostic section listing
unmatched local author names because they require instructor review. Ambiguous
matches must also be reported rather than silently assigned.

### Git history

Read local Git history only. Exclude commits authored by the instructor
(`David Whitlock`) and include commits authored by matched students. Also
exclude every merge commit (a commit with more than one parent). Do not filter
by changed files, branch names beyond the current `HEAD`, commit message, or
date. Include commits from any calendar date, including dates on which no class
meeting occurred.

Use the Git author timestamp for both grouping and displayed time. Convert it
to the U.S. Pacific time zone (`America/Los_Angeles`). Preserve every
qualifying commit, including multiple commits on one date and duplicate
one-line messages.

### Schedule

Parse the schedule JSON using its established structure:

- `meetings[]` contains meeting dates.
- `lectures[]` corresponds to `meetings[]` by index.
- `lectures[].topics.pairing` identifies pair-programming activities.
- `lectures[].topics.mobbing` identifies mob-programming activities.

The schedule is used only to label a commit date. It must not decide whether a
commit is included or associate a commit with a code path/kata based on changed
files. A date matching a pair or mob entry receives the date, activity type,
and kata title. Other commit dates remain included with the date only.

## Report structure

Generate a simple standalone HTML document without colors or decorative
formatting, optimized for copying a student's information into Canvas.

The report should be ordered as follows:

1. An unmatched/ambiguous local author diagnostic section.
2. Student sections ordered by display name.
3. Within each student, commit dates newest first.
4. Within each date, commits newest first.

Each student section should contain the student's name and GitHub username.
Each date heading should contain the Pacific-local date and, when available,
the scheduled activity type and kata title. Each commit entry should contain
the Pacific-local author time followed by the commit subject's one-line
message. Do not include commit hashes, URLs, repository paths, or grading
conclusions.

Include students with no qualifying commits so the instructor can distinguish
zero activity from missing roster data.

Instructor-authored commits must not appear in student sections or unmatched
author diagnostics.

## Incremental implementation approach

Work in small, independently testable increments:

1. **Add the command shell.** Register `githubCommitsReport` in `GraderTools`,
   validate exactly four positional arguments, and add usage/error tests.
2. **Add the local Git history reader and raw-record HTML.** Read commits
   reachable from `HEAD`, capture author name, author timestamp, parent count,
   and one-line subject, and exclude merge commits and instructor-authored
   commits. Initially test the command-output parser with synthetic Git output
   rather than creating temporary repositories; add real repository integration
   coverage later if command invocation or Git behavior requires it. Generate a
   deliberately simple HTML file with one ungrouped entry per parsed commit,
   showing the author, Pacific-local timestamp, and subject. Do not group,
   sort, apply schedule labels, or use the gradebook yet.
3. **Add report-domain aggregation.** Separate Git extraction from report data
   so later roster and schedule enrichment does not require rewriting the
   renderer. Add ordering, duplicate-message, and empty-result tests.
4. **Integrate gradebook parsing.** Reuse `GradeBook`, `Student`, and
   `XmlGradeBookParser` to map exact normalized Git author names to student
   GitHub usernames. Add zero-commit students, unmatched/ambiguous diagnostics
   at the beginning of the report, and tests for instructor exclusion and
   identity matching.
5. **Integrate schedule parsing.** Reuse the existing JSON-P dependencies and
   schedule parsing conventions to map indexed `meetings[]` and
   `lectures[].topics.pairing`/`mobbing` entries to date labels. Add labels
   without filtering commits by date or changed files.
6. **Complete the command-level behavior.** Add the full end-to-end test using
   `InvokeMainTestCase` if appropriate, verify malformed-input and output-file
   failure behavior, and update the command usage documentation.
7. **Run final validation.** Run the targeted grader tests after each step,
   then the full grader module tests and reactor verification.

## Validation

The repository owner will run Maven validation. The intended targeted command
is:

```text
./mvnw --batch-mode -pl grader -am test
```

The full reactor verification remains:

```text
./mvnw --batch-mode verify --file pom.xml
```
