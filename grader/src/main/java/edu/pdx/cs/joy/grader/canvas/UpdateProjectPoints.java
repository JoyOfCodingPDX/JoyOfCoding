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
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Updates Canvas point values for the Winter 2027 project assignments.
 */
public class UpdateProjectPoints {
  private static final URI DEFAULT_CANVAS_BASE_URI = URI.create("https://canvas.pdx.edu");
  private static final String WINTER_2027_TERM = "Winter 2027";
  private static final Pattern NEXT_LINK_PATTERN = Pattern.compile("<([^>]+)>;\\s*rel=\"next\"");

  private final HttpClient httpClient;
  private final URI canvasBaseUri;

  public UpdateProjectPoints() {
    this(HttpClient.newHttpClient(), DEFAULT_CANVAS_BASE_URI);
  }

  @VisibleForTesting
  UpdateProjectPoints(HttpClient httpClient, URI canvasBaseUri) {
    this.httpClient = httpClient;
    this.canvasBaseUri = canvasBaseUri;
  }

  public static void main(String[] args) throws IOException, InterruptedException {
    try {
      new UpdateProjectPoints().run(args, System.out);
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

    List<ProjectPoints> projects = getProjects(gradeBook);
    CanvasCourse course = findCourse(apiToken);
    Map<String, CanvasAssignment> assignments = getAssignments(apiToken, course.id());
    List<ProjectResult> results = new ArrayList<>();

    for (ProjectPoints project : projects) {
      CanvasAssignment assignment = assignments.get(canvasName(project.name()));
      if (assignment == null) {
        throw new IllegalStateException("No Canvas assignment found named \"" + canvasName(project.name()) + "\"");
      }
      if (arguments.dryRun()) {
        results.add(new ProjectResult(project, assignment, "DRY_RUN"));
      } else {
        updatePoints(apiToken, course.id(), assignment.id(), project.points());
        results.add(new ProjectResult(project, assignment, "UPDATED"));
      }
    }

    writeResults(arguments.outputCsv(), results);
    printResults(out, course, arguments.dryRun(), arguments.outputCsv(), results);
  }

  private static List<ProjectPoints> getProjects(GradeBook gradeBook) {
    List<ProjectPoints> projects = gradeBook.assignmentsStream()
      .filter(assignment -> assignment.getType() == Assignment.AssignmentType.PROJECT)
      .filter(assignment -> assignment.getName().matches("Project[1-6]"))
      .map(assignment -> new ProjectPoints(assignment.getName(), assignment.getPoints()))
      .sorted(Comparator.comparing(ProjectPoints::name))
      .toList();
    if (projects.size() != 6) {
      throw new IllegalStateException("Expected Project1 through Project6, found " + projects.size());
    }
    return projects;
  }

  private static String canvasName(String gradeBookName) {
    return gradeBookName.replace("Project", "Project ");
  }

  private static Arguments parseArguments(String[] args) {
    if (args.length < 3) {
      throw new IllegalArgumentException(
        "Usage: updateProjectPoints apiTokenFile gradeBookXml outputCsv [--execute]");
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

  private CanvasCourse findCourse(String apiToken) throws IOException, InterruptedException {
    List<CanvasCourse> matches = new ArrayList<>();
    URI nextPage = canvasBaseUri.resolve("/api/v1/courses?include%5B%5D=term&per_page=100");
    while (nextPage != null) {
      HttpResponse<String> response = send(nextPage, apiToken, HttpRequest.BodyPublishers.noBody(), "GET");
      for (CanvasCourse course : parseCourses(response.body())) {
        if (WINTER_2027_TERM.equals(course.termName())) {
          matches.add(course);
        }
      }
      nextPage = nextPage(response.headers().allValues("Link"));
    }
    if (matches.isEmpty()) {
      throw new IllegalStateException("No Canvas course found for term \"" + WINTER_2027_TERM + "\"");
    }
    if (matches.size() > 1) {
      throw new IllegalStateException("Multiple Canvas courses found for term \"" + WINTER_2027_TERM + "\": " +
        matches.stream().map(CanvasCourse::name).sorted().toList());
    }
    return matches.get(0);
  }

  private Map<String, CanvasAssignment> getAssignments(String apiToken, int courseId)
    throws IOException, InterruptedException {
    Map<String, CanvasAssignment> assignments = new HashMap<>();
    URI nextPage = canvasBaseUri.resolve("/api/v1/courses/" + courseId + "/assignments?per_page=100");
    while (nextPage != null) {
      HttpResponse<String> response = send(nextPage, apiToken, HttpRequest.BodyPublishers.noBody(), "GET");
      for (CanvasAssignment assignment : parseAssignments(response.body())) {
        CanvasAssignment previous = assignments.put(assignment.name(), assignment);
        if (previous != null) {
          throw new IllegalStateException("Canvas course " + courseId +
            " has multiple assignments named \"" + assignment.name() + "\"");
        }
      }
      nextPage = nextPage(response.headers().allValues("Link"));
    }
    return assignments;
  }

  private void updatePoints(String apiToken, int courseId, int assignmentId, double points)
    throws IOException, InterruptedException {
    URI uri = canvasBaseUri.resolve("/api/v1/courses/" + courseId + "/assignments/" + assignmentId);
    String body = URLEncoder.encode("assignment[points_possible]", StandardCharsets.UTF_8) + "=" +
      URLEncoder.encode(String.valueOf(points), StandardCharsets.UTF_8);
    send(uri, apiToken, HttpRequest.BodyPublishers.ofString(body), "PUT");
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

  @VisibleForTesting
  static List<CanvasCourse> parseCourses(String json) {
    List<CanvasCourse> courses = new ArrayList<>();
    try (JsonReader reader = Json.createReader(new StringReader(json))) {
      JsonArray values = reader.readArray();
      for (JsonValue value : values) {
        if (value.getValueType() != JsonValue.ValueType.OBJECT) {
          continue;
        }
        JsonObject course = value.asJsonObject();
        JsonValue id = course.get("id");
        JsonValue name = course.get("name");
        JsonObject term = course.getJsonObject("term");
        JsonValue termName = term == null ? null : term.get("name");
        if (id instanceof JsonNumber && name instanceof JsonString && termName instanceof JsonString) {
          courses.add(new CanvasCourse(((JsonNumber) id).intValue(), ((JsonString) name).getString(),
            ((JsonString) termName).getString()));
        }
      }
    }
    return courses;
  }

  @VisibleForTesting
  static List<CanvasAssignment> parseAssignments(String json) {
    List<CanvasAssignment> assignments = new ArrayList<>();
    try (JsonReader reader = Json.createReader(new StringReader(json))) {
      JsonArray values = reader.readArray();
      for (JsonValue value : values) {
        if (value.getValueType() != JsonValue.ValueType.OBJECT) {
          continue;
        }
        JsonObject assignment = value.asJsonObject();
        JsonValue id = assignment.get("id");
        JsonValue name = assignment.get("name");
        JsonValue points = assignment.get("points_possible");
        if (id instanceof JsonNumber && name instanceof JsonString && points instanceof JsonNumber) {
          assignments.add(new CanvasAssignment(((JsonNumber) id).intValue(),
            ((JsonString) name).getString(), ((JsonNumber) points).doubleValue()));
        }
      }
    }
    return assignments;
  }

  private static URI nextPage(List<String> linkHeaders) {
    for (String linkHeader : linkHeaders) {
      Matcher matcher = NEXT_LINK_PATTERN.matcher(linkHeader);
      if (matcher.find()) {
        return URI.create(matcher.group(1));
      }
    }
    return null;
  }

  private static void writeResults(Path outputCsv, List<ProjectResult> results) throws IOException {
    Path parent = outputCsv.toAbsolutePath().getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    try (Writer writer = Files.newBufferedWriter(outputCsv, StandardCharsets.UTF_8);
         CSVWriter csv = new CSVWriter(writer)) {
      csv.writeNext(new String[] { "assignment_name", "assignment_id", "old_points", "new_points", "status" });
      for (ProjectResult result : results) {
        csv.writeNext(new String[] {
          result.project().name(), String.valueOf(result.assignment().id()),
          String.valueOf(result.assignment().points()), String.valueOf(result.project().points()), result.status()
        });
      }
    }
  }

  private static void printResults(PrintStream out, CanvasCourse course, boolean dryRun, Path outputCsv,
                                  List<ProjectResult> results) {
    out.println((dryRun ? "Dry run for " : "Updated project points in ") + course.name());
    results.forEach(result -> out.println(result.status() + ": " + result.project().name() + " " +
      result.assignment().points() + " -> " + result.project().points()));
    out.println("Wrote " + outputCsv);
  }

  private static void usage(String message) {
    System.err.println("** " + message);
    System.err.println();
    System.err.println("usage: java UpdateProjectPoints apiTokenFile gradeBookXml outputCsv [--execute]");
    System.err.println("  By default, the tool performs a dry run. Use --execute to update Canvas.");
    System.exit(1);
  }

  private record Arguments(Path apiTokenFile, Path gradeBookFile, Path outputCsv, boolean execute) {
    boolean dryRun() {
      return !execute;
    }
  }

  record CanvasCourse(int id, String name, String termName) {
  }

  record CanvasAssignment(int id, String name, double points) {
  }

  private record ProjectPoints(String name, double points) {
  }

  private record ProjectResult(ProjectPoints project, CanvasAssignment assignment, String status) {
  }
}
