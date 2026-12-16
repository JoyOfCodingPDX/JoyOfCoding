package edu.pdx.cs.joy.grader.canvas;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import edu.pdx.cs.joy.grader.gradebook.Assignment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class CreateEngagementQuizzesTest {

  @Test
  void dryRunWritesAllEngagementQuizzesWithoutPosting(@TempDir File tempDirectory)
    throws IOException, InterruptedException {
    File tokenFile = writeFile(tempDirectory, "canvas-token.txt", "canvas-token");
    File gradeBookFile = writeGradeBook(tempDirectory);
    Path outputFile = tempDirectory.toPath().resolve("engagement-quizzes.csv");
    List<String> methods = new ArrayList<>();

    HttpServer server = createServer((exchange, ignored) -> {
      methods.add(exchange.getRequestMethod());
      if (exchange.getRequestURI().getPath().equals("/api/v1/courses")) {
        respond(exchange, 200, """
          [{"id":42,"name":"The Joy of Coding","term":{"name":"Winter 2027"}}]
          """);

      } else {
        respond(exchange, 200, "[]");
      }
    });

    try {
      ByteArrayOutputStream output = new ByteArrayOutputStream();
      CreateEngagementQuizzes tool =
        new CreateEngagementQuizzes(HttpClient.newHttpClient(), canvasBaseUri(server));
      tool.run(new String[] {
        tokenFile.getAbsolutePath(), gradeBookFile.getAbsolutePath(), outputFile.toString()
      }, new PrintStream(output, true, StandardCharsets.UTF_8));

      String csv = Files.readString(outputFile);
      assertEquals(21, csv.lines().count());
      assertThat(csv, containsString("2027-01-04 Preparation"));
      assertThat(csv, containsString("DRY_RUN"));
      assertThat(csv, containsString("2027-01-04T17:35:00-08:00"));
      assertThat(methods, equalTo(List.of("GET", "GET")));
    } finally {
      server.stop(0);
    }
  }

  @Test
  void executeCreatesUnpublishedEmptyQuizzesAndSkipsExistingQuiz(@TempDir File tempDirectory)
    throws IOException, InterruptedException {
    File tokenFile = writeFile(tempDirectory, "canvas-token.txt", "canvas-token");
    File gradeBookFile = writeGradeBook(tempDirectory);
    Path outputFile = tempDirectory.toPath().resolve("engagement-quizzes.csv");
    List<String> postBodies = new ArrayList<>();

    HttpServer server = createServer((exchange, ignored) -> {
      String path = exchange.getRequestURI().getPath();
      if (path.equals("/api/v1/courses")) {
        respond(exchange, 200, """
          [{"id":42,"name":"The Joy of Coding","term":{"name":"Winter 2027"}}]
          """);

      } else if (path.equals("/api/v1/courses/42/quizzes") &&
        "GET".equals(exchange.getRequestMethod())) {
        respond(exchange, 200, """
          [{"id":900,"assignment_id":1900,"title":"2027-01-04 Preparation"}]
          """);

      } else if (path.equals("/api/v1/courses/42/quizzes") &&
        "POST".equals(exchange.getRequestMethod())) {
        postBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        respond(exchange, 201, "{\"id\":" + (1000 + postBodies.size()) +
          ",\"assignment_id\":" + (2000 + postBodies.size()) + "}");

      } else {
        respond(exchange, 404, "{}");
      }
    });

    try {
      CreateEngagementQuizzes tool =
        new CreateEngagementQuizzes(HttpClient.newHttpClient(), canvasBaseUri(server));
      tool.run(new String[] {
        tokenFile.getAbsolutePath(), gradeBookFile.getAbsolutePath(), outputFile.toString(), "--execute"
      }, new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));

      String csv = Files.readString(outputFile);
      assertThat(postBodies.size(), equalTo(19));
      assertThat(csv, containsString("\"2027-01-04 Preparation\",\"900\",\"1900\",\"EXISTING\""));
      assertThat(postBodies.get(0), containsString("quiz%5Bquiz_type%5D=graded_survey"));
      assertThat(postBodies.get(0), containsString("quiz%5Bpoints_possible%5D=0.5"));
      assertThat(postBodies.get(0), containsString("quiz%5Bpublished%5D=false"));
      assertThat(postBodies.get(0), containsString("quiz%5Bunlock_at%5D=2027-01-04T19%3A05%3A00-08%3A00"));
    } finally {
      server.stop(0);
    }
  }

  @Test
  void quizUnlocksTenMinutesBeforeDueDate() {
    Assignment assignment = new Assignment("survey", 0.5);
    assignment.setType(Assignment.AssignmentType.ENGAGEMENT);
    assignment.setDueDate(LocalDateTime.of(2027, 3, 8, 19, 15));
    CreateEngagementQuizzes.QuizTiming timing = CreateEngagementQuizzes.quizTiming(assignment);

    assertThat(timing.dueAt(), equalTo("2027-03-08T19:15:00-08:00"));
    assertThat(timing.unlockAt(), equalTo("2027-03-08T19:05:00-08:00"));
  }

  private static File writeGradeBook(File directory) throws IOException {
    StringBuilder assignments = new StringBuilder();
    for (int i = 0; i < 20; i++) {
      String date = switch (i / 2) {
        case 0 -> "2027-01-04";
        case 1 -> "2027-01-11";
        case 2 -> "2027-01-13";
        case 3 -> "2027-01-25";
        case 4 -> "2027-02-01";
        case 5 -> "2027-02-08";
        case 6 -> "2027-02-15";
        case 7 -> "2027-02-22";
        case 8 -> "2027-03-01";
        default -> "2027-03-08";
      };
      String purpose = i % 2 == 0 ? "Preparation" : "Presence";
      String time = i % 2 == 0 ? "17:35:00" : "19:15:00";
      assignments.append("""
        <assignment type="ENGAGEMENT">
        <name>%s %s</name>
        <points>0.5</points>
        <due-date>%sT%s</due-date>
        </assignment>
        """.formatted(date, purpose, date, time));
    }

    return writeFile(directory, "winter2027.xml", """
      <!DOCTYPE gradebook PUBLIC "-//Joy of Coding at PSU//DTD Grade Book//EN"
        "http://www.cs.pdx.edu/~whitlock/dtds/gradebook.dtd">
      <gradebook>
      <name>Winter 2027</name>
      <assignments>
      %s
      </assignments>
      <students/>
      </gradebook>
      """.formatted(assignments));
  }

  private static File writeFile(File directory, String name, String contents) throws IOException {
    File file = new File(directory, name);
    Files.writeString(file.toPath(), contents);
    return file;
  }

  private static HttpServer createServer(RequestHandler handler) throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
    server.createContext("/", exchange -> {
      try {
        handler.handle(exchange, URI.create("http://localhost:" + server.getAddress().getPort()));
      } finally {
        exchange.close();
      }
    });
    server.start();
    return server;
  }

  private static URI canvasBaseUri(HttpServer server) {
    return URI.create("http://localhost:" + server.getAddress().getPort());
  }

  private static void respond(HttpExchange exchange, int statusCode, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(statusCode, bytes.length);
    exchange.getResponseBody().write(bytes);
  }

  @FunctionalInterface
  private interface RequestHandler {
    void handle(HttpExchange exchange, URI baseUri) throws IOException;
  }

}
