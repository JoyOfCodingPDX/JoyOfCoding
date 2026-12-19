package edu.pdx.cs.joy.grader.canvas;

import com.google.common.annotations.VisibleForTesting;
import com.opencsv.CSVWriter;
import edu.pdx.cs.joy.ParserException;
import edu.pdx.cs.joy.grader.gradebook.Assignment;
import edu.pdx.cs.joy.grader.gradebook.GradeBook;
import edu.pdx.cs.joy.grader.gradebook.XmlGradeBookParser;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;

import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.io.Writer;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Creates empty, unpublished Classic Canvas quizzes for Winter 2027 engagement
 * assignments.
 */
public class CreateEngagementQuizzes {
  static final URI DEFAULT_CANVAS_BASE_URI = URI.create("https://canvas.pdx.edu");
  static final String WINTER_2027_TERM = "Winter 2027";
  static final int UNLOCK_MINUTES_BEFORE_DUE = 10;
  static final String QUIZ_TYPE = "graded_survey";
  private static final ZoneId PACIFIC_TIME_ZONE = ZoneId.of("America/Los_Angeles");
  private static final DateTimeFormatter CANVAS_DATE_TIME_FORMAT = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
  private static final Pattern NEXT_LINK_PATTERN = Pattern.compile("<([^>]+)>;\\s*rel=\"next\"");

  private final HttpClient httpClient;
  private final URI canvasBaseUri;

  public CreateEngagementQuizzes() {
    this(HttpClient.newHttpClient(), DEFAULT_CANVAS_BASE_URI);
  }

  @VisibleForTesting
  CreateEngagementQuizzes(HttpClient httpClient, URI canvasBaseUri) {
    this.httpClient = httpClient;
    this.canvasBaseUri = canvasBaseUri;
  }

  public static void main(String[] args) throws IOException, InterruptedException {
    try {
      new CreateEngagementQuizzes().run(args, System.out);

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

    List<EngagementAssignment> assignments = getEngagementAssignments(gradeBook);
    if (assignments.size() != 20) {
      throw new IllegalStateException("Expected 20 engagement assignments, found " + assignments.size());
    }

    CanvasCourse course = findCourse(apiToken, WINTER_2027_TERM);
    Map<String, CanvasQuiz> quizzesByTitle = getQuizzes(apiToken, course.id());
    List<QuizResult> results = new ArrayList<>();

    for (EngagementAssignment assignment : assignments) {
      QuizTiming timing = QuizTiming.forAssignment(assignment);
      CanvasQuiz existingQuiz = quizzesByTitle.get(assignment.name());
      if (existingQuiz != null) {
        results.add(QuizResult.existing(assignment, existingQuiz, timing));
        continue;
      }

      if (arguments.dryRun()) {
        results.add(QuizResult.dryRun(assignment, timing));

      } else {
        CanvasQuiz createdQuiz = createQuiz(apiToken, course.id(), assignment, timing);
        results.add(QuizResult.created(assignment, createdQuiz, timing));
      }
    }

    writeResults(arguments.outputFile(), results);
    printResults(out, course, arguments.dryRun(), arguments.outputFile(), results);
  }

  @VisibleForTesting
  static List<EngagementAssignment> getEngagementAssignments(GradeBook gradeBook) {
    return gradeBook.assignmentsStream()
      .filter(assignment -> assignment.getType() == Assignment.AssignmentType.ENGAGEMENT)
      .sorted(Comparator.comparing(Assignment::getName))
      .map(EngagementAssignment::from)
      .toList();
  }

  @VisibleForTesting
  static QuizTiming quizTiming(Assignment assignment) {
    return QuizTiming.forAssignment(EngagementAssignment.from(assignment));
  }

  private static Arguments parseArguments(String[] args) {
    if (args.length < 3) {
      throw new IllegalArgumentException("Usage: createEngagementQuizzes apiTokenFile gradeBookXml outputCsv [--execute]");
    }
    if (args.length > 4 || (args.length == 4 && !"--execute".equals(args[3]))) {
      throw new IllegalArgumentException("Unknown command-line arguments");
    }

    return new Arguments(Path.of(args[0]), Path.of(args[1]), Path.of(args[2]), args.length == 4);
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

  private CanvasCourse findCourse(String apiToken, String termName) throws IOException, InterruptedException {
    List<CanvasCourse> matches = new ArrayList<>();
    URI nextPage = canvasBaseUri.resolve("/api/v1/courses?include%5B%5D=term&per_page=100");

    while (nextPage != null) {
      HttpResponse<String> response = invokeCanvas(nextPage, apiToken, HttpRequest.BodyPublishers.noBody());
      for (CanvasCourse course : parseCourses(response.body())) {
        if (termName.equals(course.termName())) {
          matches.add(course);
        }
      }
      nextPage = getNextPage(response.headers());
    }

    if (matches.isEmpty()) {
      throw new IllegalStateException("No Canvas course found for term \"" + termName + "\"");
    }
    if (matches.size() > 1) {
      throw new IllegalStateException("Multiple Canvas courses found for term \"" + termName + "\": " +
        matches.stream().map(CanvasCourse::description).sorted().toList());
    }

    return matches.get(0);
  }

  private Map<String, CanvasQuiz> getQuizzes(String apiToken, int courseId)
    throws IOException, InterruptedException {
    Map<String, CanvasQuiz> quizzes = new java.util.HashMap<>();
    URI nextPage = canvasBaseUri.resolve("/api/v1/courses/" + courseId + "/quizzes?per_page=100");

    while (nextPage != null) {
      HttpResponse<String> response = invokeCanvas(nextPage, apiToken, HttpRequest.BodyPublishers.noBody());
      for (CanvasQuiz quiz : parseQuizzes(response.body())) {
        CanvasQuiz previous = quizzes.put(quiz.title(), quiz);
        if (previous != null) {
          throw new IllegalStateException("Canvas course " + courseId +
            " has multiple quizzes named \"" + quiz.title() + "\"");
        }
      }
      nextPage = getNextPage(response.headers());
    }

    return quizzes;
  }

  private CanvasQuiz createQuiz(String apiToken, int courseId, EngagementAssignment assignment, QuizTiming timing)
    throws IOException, InterruptedException {
    String body = form(
      "quiz[title]", assignment.name(),
      "quiz[quiz_type]", QUIZ_TYPE,
      "quiz[points_possible]", String.valueOf(assignment.points()),
      "quiz[due_at]", timing.dueAt(),
      "quiz[unlock_at]", timing.unlockAt(),
      "quiz[published]", "false"
    );
    URI uri = canvasBaseUri.resolve("/api/v1/courses/" + courseId + "/quizzes");
    HttpResponse<String> response = invokeCanvas(uri, apiToken, HttpRequest.BodyPublishers.ofString(body));
    JsonObject quiz = parseObject(response.body());
    JsonValue id = quiz.get("id");
    if (!(id instanceof JsonNumber)) {
      throw new IOException("Canvas response for \"" + assignment.name() + "\" has no quiz ID");
    }
    JsonValue assignmentId = quiz.get("assignment_id");
    Integer parsedAssignmentId = assignmentId instanceof JsonNumber
      ? ((JsonNumber) assignmentId).intValue()
      : null;
    return new CanvasQuiz(((JsonNumber) id).intValue(), assignment.name(), parsedAssignmentId);
  }

  private HttpResponse<String> invokeCanvas(URI uri, String apiToken, HttpRequest.BodyPublisher body)
    throws IOException, InterruptedException {
    if (!isCanvasUri(uri)) {
      throw new IllegalArgumentException("Canvas API returned an unexpected URI: " + uri);
    }

    HttpRequest.Builder request = HttpRequest.newBuilder(uri)
      .header("Authorization", "Bearer " + apiToken)
      .header("Accept", "application/json");
    if (body.contentLength() == 0) {
      request.GET();
    } else {
      request.header("Content-Type", "application/x-www-form-urlencoded")
        .POST(body);
    }

    HttpResponse<String> response = this.httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString());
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

  @VisibleForTesting
  static List<CanvasCourse> parseCourses(String json) {
    List<CanvasCourse> courses = new ArrayList<>();
    try (JsonReader reader = Json.createReader(new StringReader(json))) {
      JsonArray jsonCourses = reader.readArray();
      for (JsonValue value : jsonCourses) {
        if (value.getValueType() != JsonValue.ValueType.OBJECT) {
          continue;
        }

        JsonObject course = value.asJsonObject();
        JsonValue id = course.get("id");
        JsonValue name = course.get("name");
        JsonObject term = course.getJsonObject("term");
        JsonValue termName = term == null ? null : term.get("name");
        if (id instanceof JsonNumber && name instanceof JsonString && termName instanceof JsonString) {
          courses.add(new CanvasCourse(
            ((JsonNumber) id).intValue(),
            ((JsonString) name).getString(),
            ((JsonString) termName).getString()));
        }
      }
    }
    return courses;
  }

  @VisibleForTesting
  static List<CanvasQuiz> parseQuizzes(String json) {
    List<CanvasQuiz> quizzes = new ArrayList<>();
    try (JsonReader reader = Json.createReader(new StringReader(json))) {
      JsonArray jsonQuizzes = reader.readArray();
      for (JsonValue value : jsonQuizzes) {
        if (value.getValueType() != JsonValue.ValueType.OBJECT) {
          continue;
        }

        JsonObject quiz = value.asJsonObject();
        JsonValue id = quiz.get("id");
        JsonValue title = quiz.get("title");
        JsonValue assignmentId = quiz.get("assignment_id");
        if (id instanceof JsonNumber && title instanceof JsonString) {
          Integer parsedAssignmentId = assignmentId instanceof JsonNumber
            ? ((JsonNumber) assignmentId).intValue()
            : null;
          quizzes.add(new CanvasQuiz(
            ((JsonNumber) id).intValue(), ((JsonString) title).getString(), parsedAssignmentId));
        }
      }
    }
    return quizzes;
  }

  private static JsonObject parseObject(String json) {
    try (JsonReader reader = Json.createReader(new StringReader(json))) {
      return reader.readObject();
    }
  }

  private static URI getNextPage(HttpHeaders headers) {
    for (String linkHeader : headers.allValues("Link")) {
      Matcher matcher = NEXT_LINK_PATTERN.matcher(linkHeader);
      if (matcher.find()) {
        return URI.create(matcher.group(1));
      }
    }
    return null;
  }

  private static String form(String... values) {
    StringBuilder body = new StringBuilder();
    for (int i = 0; i < values.length; i += 2) {
      if (body.length() > 0) {
        body.append('&');
      }
      body.append(URLEncoder.encode(values[i], StandardCharsets.UTF_8));
      body.append('=');
      body.append(URLEncoder.encode(values[i + 1], StandardCharsets.UTF_8));
    }
    return body.toString();
  }

  private static void writeResults(Path outputFile, List<QuizResult> results) throws IOException {
    Path parent = outputFile.toAbsolutePath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }

    try (Writer writer = Files.newBufferedWriter(outputFile, StandardCharsets.UTF_8);
         CSVWriter csv = new CSVWriter(writer)) {
      csv.writeNext(new String[] { "assignment_name", "quiz_id", "assignment_id", "status", "due_at", "unlock_at" });
      for (QuizResult result : results) {
        csv.writeNext(new String[] {
          result.assignment().name(),
          result.quizId().map(String::valueOf).orElse(""),
          result.assignmentId().map(String::valueOf).orElse(""),
          result.status(),
          result.timing().map(QuizTiming::dueAt).orElse(""),
          result.timing().map(QuizTiming::unlockAt).orElse("")
        });
      }
    }
  }

  private static void printResults(PrintStream out, CanvasCourse course, boolean dryRun, Path outputFile,
                                  List<QuizResult> results) {
    out.println((dryRun ? "Dry run for " : "Created quizzes in ") + course.description());
    results.forEach(result -> out.println(result.status() + ": " + result.assignment().name() +
      result.quizId().map(id -> " (" + id + ")").orElse("")));
    out.println("Wrote " + outputFile);
  }

  private static void usage(String message) {
    System.err.println("** " + message);
    System.err.println();
    System.err.println("usage: java CreateEngagementQuizzes apiTokenFile gradeBookXml outputCsv [--execute]");
    System.err.println("  By default, the tool performs a dry run. Use --execute to create quizzes.");
    System.exit(1);
  }

  private record Arguments(Path apiTokenFile, Path gradeBookFile, Path outputFile, boolean execute) {
    boolean dryRun() {
      return !execute;
    }
  }

  record CanvasCourse(int id, String description, String termName) {
  }

  record CanvasQuiz(int id, String title, Integer assignmentId) {
  }

  record EngagementAssignment(String name, double points, LocalDateTime dueDate) {
    static EngagementAssignment from(Assignment assignment) {
      if (assignment.getDueDate() == null) {
        throw new IllegalStateException("Engagement assignment \"" + assignment.getName() + "\" has no due date");
      }
      return new EngagementAssignment(assignment.getName(), assignment.getPoints(), assignment.getDueDate());
    }
  }

  record QuizTiming(String dueAt, String unlockAt) {
    static QuizTiming forAssignment(EngagementAssignment assignment) {
      OffsetDateTime dueAt = assignment.dueDate().atZone(PACIFIC_TIME_ZONE).toOffsetDateTime();
      OffsetDateTime unlockAt = dueAt.minusMinutes(UNLOCK_MINUTES_BEFORE_DUE);
      return new QuizTiming(
        CANVAS_DATE_TIME_FORMAT.format(dueAt),
        CANVAS_DATE_TIME_FORMAT.format(unlockAt));
    }
  }

  record QuizResult(EngagementAssignment assignment, Optional<Integer> quizId, Optional<Integer> assignmentId,
                   String status,
                   Optional<QuizTiming> timing) {
    static QuizResult existing(EngagementAssignment assignment, CanvasQuiz quiz, QuizTiming timing) {
      return new QuizResult(assignment, Optional.of(quiz.id()), Optional.ofNullable(quiz.assignmentId()),
        "EXISTING", Optional.of(timing));
    }

    static QuizResult dryRun(EngagementAssignment assignment, QuizTiming timing) {
      return new QuizResult(assignment, Optional.empty(), Optional.empty(), "DRY_RUN", Optional.of(timing));
    }

    static QuizResult created(EngagementAssignment assignment, CanvasQuiz quiz, QuizTiming timing) {
      return new QuizResult(assignment, Optional.of(quiz.id()), Optional.ofNullable(quiz.assignmentId()),
        "CREATED", Optional.of(timing));
    }
  }
}
