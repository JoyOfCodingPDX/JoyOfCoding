package edu.pdx.cs.joy.grader.canvas;

import com.google.common.annotations.VisibleForTesting;
import com.opencsv.CSVReader;
import edu.pdx.cs.joy.ParserException;
import edu.pdx.cs.joy.grader.gradebook.Assignment;
import edu.pdx.cs.joy.grader.gradebook.GradeBook;
import edu.pdx.cs.joy.grader.gradebook.XmlGradeBookParser;

import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.io.Writer;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Renames the Winter 2027 engagement quizzes and their associated assignments.
 */
public class RenameEngagementQuizzes {
  private static final URI DEFAULT_CANVAS_BASE_URI = URI.create("https://canvas.pdx.edu");
  private static final String WINTER_2027_TERM = "Winter 2027";
  private static final LocalTime PREPARATION_TIME = LocalTime.of(17, 35);
  private static final LocalTime PRESENCE_TIME = LocalTime.of(19, 15);

  private final HttpClient httpClient;
  private final URI canvasBaseUri;

  public RenameEngagementQuizzes() {
    this(HttpClient.newHttpClient(), DEFAULT_CANVAS_BASE_URI);
  }

  @VisibleForTesting
  RenameEngagementQuizzes(HttpClient httpClient, URI canvasBaseUri) {
    this.httpClient = httpClient;
    this.canvasBaseUri = canvasBaseUri;
  }

  public static void main(String[] args) throws IOException, InterruptedException {
    try {
      new RenameEngagementQuizzes().run(args, System.out);
    } catch (IllegalArgumentException | IllegalStateException ex) {
      usage(ex.getMessage());
    }
  }

  @VisibleForTesting
  void run(String[] args, PrintStream out) throws IOException, InterruptedException {
    Arguments arguments = parseArguments(args);
    String apiToken = readApiToken(arguments.apiTokenFile());
    GradeBook gradeBook = readGradeBook(arguments.gradeBookFile());
    if (!WINTER_2027_TERM.equals(gradeBook.getClassName())) {
      throw new IllegalArgumentException("Grade book must be for " + WINTER_2027_TERM);
    }

    List<Assignment> assignments = engagementAssignments(gradeBook);
    List<RenameTarget> targets = readTargets(arguments.inputCsv(), assignments);
    CanvasCourse course = findCourse(apiToken);
    List<RenameResult> results = new ArrayList<>();

    for (RenameTarget target : targets) {
      if (arguments.dryRun()) {
        results.add(new RenameResult(target, "DRY_RUN"));
      } else {
        renameQuiz(apiToken, course.id(), target);
        renameAssignment(apiToken, course.id(), target);
        results.add(new RenameResult(target, "RENAMED"));
      }
    }

    writeResults(arguments.outputCsv(), results);
    printResults(out, course, arguments.dryRun(), arguments.outputCsv(), results);
  }

  private static List<Assignment> engagementAssignments(GradeBook gradeBook) {
    return gradeBook.assignmentsStream()
      .filter(assignment -> assignment.getType() == Assignment.AssignmentType.ENGAGEMENT)
      .sorted(Comparator.comparing(Assignment::getDueDate))
      .toList();
  }

  private static Arguments parseArguments(String[] args) {
    if (args.length < 4) {
      throw new IllegalArgumentException(
        "Usage: renameEngagementQuizzes apiTokenFile gradeBookXml inputCsv outputCsv [--execute]");
    }
    if (args.length > 5 || (args.length == 5 && !"--execute".equals(args[4]))) {
      throw new IllegalArgumentException("Unknown command-line arguments");
    }
    return new Arguments(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]), Path.of(args[3]), args.length == 5);
  }

  private static String readApiToken(Path apiTokenFile) throws IOException {
    if (!Files.exists(apiTokenFile)) {
      throw new IllegalArgumentException("Canvas API token file \"" + apiTokenFile + "\" does not exist");
    }
    String apiToken = Files.readString(apiTokenFile).trim();
    if (apiToken.isEmpty()) {
      throw new IllegalArgumentException("Canvas API token file \"" + apiTokenFile + "\" is empty");
    }
    return apiToken;
  }

  private static GradeBook readGradeBook(Path gradeBookFile) throws IOException {
    try {
      return new XmlGradeBookParser(gradeBookFile.toFile()).parse();
    } catch (ParserException ex) {
      throw new IOException("Could not parse grade book " + gradeBookFile, ex);
    }
  }

  private static List<RenameTarget> readTargets(Path inputCsv, List<Assignment> assignments) throws IOException {
    try (CSVReader reader = new CSVReader(Files.newBufferedReader(inputCsv, StandardCharsets.UTF_8))) {
      String[] header = reader.readNext();
      if (header == null) {
        throw new IllegalArgumentException("Engagement quiz CSV is empty");
      }
      int oldNameIndex = columnIndex(header, "assignment_name");
      int quizIdIndex = columnIndex(header, "quiz_id");
      int assignmentIdIndex = columnIndex(header, "assignment_id");
      List<RenameTarget> targets = new ArrayList<>();
      String[] row;
      while ((row = reader.readNext()) != null) {
        if (row.length <= Math.max(oldNameIndex, Math.max(quizIdIndex, assignmentIdIndex))) {
          throw new IllegalArgumentException("Engagement quiz CSV contains a short row");
        }
        String oldName = row[oldNameIndex];
        String quizId = row[quizIdIndex];
        String assignmentId = row[assignmentIdIndex];
        if (!"CREATED".equals(row[columnIndex(header, "status")]) &&
          !"EXISTING".equals(row[columnIndex(header, "status")])) {
          throw new IllegalArgumentException("CSV row for \"" + oldName + "\" does not identify an existing quiz");
        }
        Assignment assignment = findAssignment(oldName, assignments);
        targets.add(new RenameTarget(oldName, newName(assignment), parseId(quizId, "quiz", oldName),
          parseId(assignmentId, "assignment", oldName)));
      }
      if (targets.size() != 20) {
        throw new IllegalArgumentException("Expected 20 engagement quizzes, found " + targets.size());
      }
      return targets;
    } catch (com.opencsv.exceptions.CsvValidationException ex) {
      throw new IOException("Could not read engagement quiz CSV " + inputCsv, ex);
    }
  }

  private static int columnIndex(String[] header, String column) {
    for (int i = 0; i < header.length; i++) {
      if (column.equals(header[i])) {
        return i;
      }
    }
    throw new IllegalArgumentException("Engagement quiz CSV is missing the \"" + column + "\" column");
  }

  private static int parseId(String value, String kind, String name) {
    try {
      return Integer.parseInt(value);
    } catch (NumberFormatException ex) {
      throw new IllegalArgumentException("CSV row for \"" + name + "\" has no valid " + kind + " ID");
    }
  }

  private static Assignment findAssignment(String oldName, List<Assignment> assignments) {
    String[] parts = oldName.split(" ", 2);
    if (parts.length != 2) {
      throw new IllegalArgumentException("Unrecognized engagement assignment name \"" + oldName + "\"");
    }
    LocalDate date;
    try {
      date = LocalDate.parse(parts[0]);
    } catch (RuntimeException ex) {
      throw new IllegalArgumentException("Unrecognized engagement assignment name \"" + oldName + "\"");
    }
    LocalTime time = "Preparation".equals(parts[1]) ? PREPARATION_TIME
      : "Presence".equals(parts[1]) ? PRESENCE_TIME : null;
    if (time == null) {
      throw new IllegalArgumentException("Unrecognized engagement assignment name \"" + oldName + "\"");
    }
    return assignments.stream()
      .filter(assignment -> LocalDateTime.of(date, time).equals(assignment.getDueDate()))
      .findFirst()
      .orElseThrow(() -> new IllegalArgumentException(
        "No matching engagement assignment in grade book for \"" + oldName + "\""));
  }

  private static String newName(Assignment assignment) {
    int session = assignment.getDueDate().getDayOfWeek().getValue() == 1
      ? sessionForMonday(assignment.getDueDate())
      : sessionForWednesday(assignment.getDueDate());
    String purpose = assignment.getDueDate().toLocalTime().equals(PREPARATION_TIME)
      ? "Preparation for Session " : "Feedback on Session ";
    return purpose + session;
  }

  private static int sessionForMonday(LocalDateTime dueDate) {
    return (int) ((dueDate.toLocalDate().toEpochDay() - LocalDate.of(2027, 1, 4).toEpochDay()) / 7) * 2 + 1;
  }

  private static int sessionForWednesday(LocalDateTime dueDate) {
    return sessionForMonday(dueDate.minusDays(2)) + 1;
  }

  private CanvasCourse findCourse(String apiToken) throws IOException, InterruptedException {
    URI uri = canvasBaseUri.resolve("/api/v1/courses?include%5B%5D=term&per_page=100");
    HttpResponse<String> response = send(uri, apiToken, HttpRequest.BodyPublishers.noBody(), "GET");
    try (jakarta.json.JsonReader reader = jakarta.json.Json.createReader(new StringReader(response.body()))) {
      for (jakarta.json.JsonValue value : reader.readArray()) {
        jakarta.json.JsonObject course = value.asJsonObject();
        jakarta.json.JsonObject term = course.getJsonObject("term");
        if (term != null && WINTER_2027_TERM.equals(term.getString("name", null))) {
          return new CanvasCourse(course.getInt("id"), course.getString("name"));
        }
      }
    }
    throw new IllegalStateException("No Canvas course found for term \"" + WINTER_2027_TERM + "\"");
  }

  private void renameQuiz(String apiToken, int courseId, RenameTarget target)
    throws IOException, InterruptedException {
    URI uri = canvasBaseUri.resolve("/api/v1/courses/" + courseId + "/quizzes/" + target.quizId());
    send(uri, apiToken, HttpRequest.BodyPublishers.ofString(body("quiz[title]", target.newName())), "PUT");
  }

  private void renameAssignment(String apiToken, int courseId, RenameTarget target)
    throws IOException, InterruptedException {
    URI uri = canvasBaseUri.resolve("/api/v1/courses/" + courseId + "/assignments/" + target.assignmentId());
    send(uri, apiToken, HttpRequest.BodyPublishers.ofString(body("assignment[name]", target.newName())), "PUT");
  }

  private HttpResponse<String> send(URI uri, String apiToken, HttpRequest.BodyPublisher body, String method)
    throws IOException, InterruptedException {
    if (!isCanvasUri(uri)) {
      throw new IllegalArgumentException("Canvas API returned an unexpected URI: " + uri);
    }
    HttpRequest.Builder request = HttpRequest.newBuilder(uri)
      .header("Authorization", "Bearer " + apiToken)
      .header("Accept", "application/json")
      .header("Content-Type", "application/x-www-form-urlencoded");
    if ("GET".equals(method)) {
      request.GET();
    } else {
      request.method(method, body);
    }
    HttpResponse<String> response = httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
    if (response.statusCode() < 200 || response.statusCode() >= 300) {
      throw new IOException("Canvas request to " + uri + " failed with status code " + response.statusCode() +
        ": " + response.body());
    }
    return response;
  }

  private boolean isCanvasUri(URI uri) {
    return canvasBaseUri.getScheme().equalsIgnoreCase(uri.getScheme())
      && canvasBaseUri.getHost().equalsIgnoreCase(uri.getHost())
      && canvasBaseUri.getPort() == uri.getPort();
  }

  private static String body(String key, String value) {
    return URLEncoder.encode(key, StandardCharsets.UTF_8) + "=" +
      URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private static void writeResults(Path outputCsv, List<RenameResult> results) throws IOException {
    Path parent = outputCsv.toAbsolutePath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    try (Writer writer = Files.newBufferedWriter(outputCsv, StandardCharsets.UTF_8);
         com.opencsv.CSVWriter csv = new com.opencsv.CSVWriter(writer)) {
      csv.writeNext(new String[] { "old_name", "new_name", "quiz_id", "assignment_id", "status" });
      for (RenameResult result : results) {
        csv.writeNext(new String[] {
          result.target().oldName(), result.target().newName(),
          String.valueOf(result.target().quizId()), String.valueOf(result.target().assignmentId()), result.status()
        });
      }
    }
  }

  private static void printResults(PrintStream out, CanvasCourse course, boolean dryRun, Path outputCsv,
                                  List<RenameResult> results) {
    out.println((dryRun ? "Dry run for " : "Renamed quizzes in ") + course.name());
    results.forEach(result -> out.println(result.status() + ": " + result.target().oldName() +
      " -> " + result.target().newName()));
    out.println("Wrote " + outputCsv);
  }

  private static void usage(String message) {
    System.err.println("** " + message);
    System.err.println();
    System.err.println("usage: java RenameEngagementQuizzes apiTokenFile gradeBookXml inputCsv outputCsv [--execute]");
    System.err.println("  By default, the tool performs a dry run. Use --execute to rename quizzes.");
    System.exit(1);
  }

  private record Arguments(Path apiTokenFile, Path gradeBookFile, Path inputCsv, Path outputCsv, boolean execute) {
    boolean dryRun() {
      return !execute;
    }
  }

  private record CanvasCourse(int id, String name) {
  }

  private record RenameTarget(String oldName, String newName, int quizId, int assignmentId) {
  }

  private record RenameResult(RenameTarget target, String status) {
  }
}
