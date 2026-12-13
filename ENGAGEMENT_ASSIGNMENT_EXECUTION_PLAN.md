# ENGAGEMENT Assignment Execution Plan

## Goal

Add an `ENGAGEMENT` assignment type to the grader so that engagement surveys can
be represented, graded, imported from Canvas, edited manually, persisted in
gradebook XML, and displayed in student reports.

## Agreed behavior

- Engagement assignments count normally toward final grades.
- Each engagement survey is worth 0.5 points.
- Scores will come from Canvas imports or manual gradebook entry.
- Engagement assignments will appear in student summary reports.
- Missing engagement work will be reported after its due date.
- Engagement assignments will never participate in quiz-dropping logic.
- Canvas names will likely include the date and survey purpose, for example:
  `2027-01-11 Preparation` and `2027-01-11 Presence`.
- D2L is no longer used. Removing D2L-related code is a separate repository
  cleanup effort, not part of the initial assignment-type implementation.

## Execution steps

### 1. Extend the assignment model

- Add `ENGAGEMENT` to `Assignment.AssignmentType`.
- Update the `Assignment` command-line editor to accept `-type ENGAGEMENT`.
- Update usage text and invalid-type handling.

### 2. Add XML persistence

- Add `ENGAGEMENT` to the assignment `type` enumeration in
  `grader/src/main/resources/edu/pdx/cs/joy/grader/gradebook.dtd`.
- Update `XmlDumper` to write `type="ENGAGEMENT"`.
- Update `XmlGradeBookParser` to read and validate the new type.
- Preserve compatibility with existing gradebook XML files.

### 3. Add gradebook UI support

- Add an “Engagement” option to `AssignmentPanel`.
- Support displaying existing engagement assignments.
- Support creating and editing engagement assignments.
- Use the existing points and due-date fields; survey creation should supply
  0.5 points.

### 4. Confirm grading and report behavior

- Verify that the existing total calculation includes engagement assignments.
- Ensure engagement assignments are not selected as quizzes for the
  lowest-quiz drop.
- Verify that summary reports show scores, due dates, and missing engagement
  work consistently with other ordinary assignments.
- Add focused tests for totals, missing grades, and report output where current
  test seams permit.

### 5. Verify Canvas integration

- Confirm that Canvas assignment matching works with date-and-purpose names.
- Ensure matched Canvas assignments receive their Canvas IDs.
- Add focused tests for exact-name and existing fallback matching behavior.
- Do not add D2L-specific behavior.

### 6. Add regression tests

Add tests covering:

- The new enum value and command-line type handling.
- XML serialization and parsing of `ENGAGEMENT`.
- Backward compatibility with existing gradebook XML.
- UI type selection/display behavior, if practical within the current UI test
  structure.
- Inclusion of 0.5-point engagement assignments in grade totals.
- Exclusion from quiz-dropping behavior.
- Summary-report output for completed and missing engagement work.

### 7. Validate the implementation

Run the focused grader tests first, then the grader module test suite with the
Maven Wrapper. Before merging, run the repository's required verification
command:

```shell
./mvnw --batch-mode verify --file pom.xml
```

## Scope boundary: D2L cleanup

Removing D2L-related code should be planned and executed separately. That work
should first inventory D2L classes, parsers, commands, tests, documentation,
and build references; then remove or replace them in a dedicated change with
its own regression testing.

## Open implementation decisions

- Whether engagement assignments should be created through a dedicated survey
  workflow or only through the existing assignment editor.
- Whether Canvas matching needs a dedicated naming convention beyond the
  proposed date-and-purpose names.
- Whether the D2L cleanup should be one change or several smaller changes
  grouped by subsystem.

## Future work: Canvas engagement-quiz creation tool

The grader currently reads Canvas data and generates grade-posting files, but it
does not create Canvas quizzes. A creation tool would need to:

1. Authenticate with a Canvas API token using the existing HTTP-client patterns
   in `CompareCanvasAndWebsiteSchedules` and `ExportCanvasSurveyResponses`.
2. Identify the target Canvas course, either from an explicit course ID or by
   selecting a course by term/name.
3. Create one Canvas quiz for each engagement assignment using Canvas's quiz
   creation endpoint.
4. Configure each quiz's title, due date, availability, point value, quiz
   type, publishing state, and other required settings.
5. Leave the quiz with zero questions; questions will be added manually later.
6. Report the created Canvas quiz IDs and assignment IDs so they can be copied
   back into the gradebook XML.
7. Support a dry-run mode, clear error reporting, and safe handling of partial
   failures so rerunning the tool does not silently create duplicates.

The implementation should likely be a new command exposed through
`GraderTools`, with a service class that accepts an injectable `HttpClient` so
Canvas requests can be tested without contacting the live service. Tests should
verify request methods, URLs, authentication headers, JSON payloads,
pagination, response validation, and failure handling.

Before implementation, decide whether the tool should create only the 20
engagement quizzes or be a reusable general-purpose Canvas quiz creator.

### Current scope for the Winter 2027 tool

- Create only the 20 Winter 2027 engagement quizzes.
- Locate the Canvas course by term/name, targeting Winter 2027.
- Create empty quiz shells with zero questions; the questions will be added
  manually later.
- Set each quiz's availability start time to 10 minutes before its due date.
- Leave every newly created quiz unpublished.
- Provide a dry-run mode.
- Detect likely duplicates before creating quizzes.
- Read the Canvas API token from a token file.
- Produce a CSV mapping engagement-assignment names to returned Canvas IDs.
- Do not write Canvas IDs back to `winter2027.xml` automatically.

The tool will use Classic Quizzes because the repository's existing Canvas code
already reads the classic
`/api/v1/courses/{course_id}/quizzes` endpoint.
