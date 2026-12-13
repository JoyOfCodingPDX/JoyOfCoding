package edu.pdx.cs.joy.grader.canvas;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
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
import java.util.ArrayList;
import java.util.List;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class RenameEngagementQuizzesTest {

  @Test
  void dryRunReportsRenamesWithoutPutting(@TempDir File tempDirectory)
    throws IOException, InterruptedException {
    File tokenFile = writeFile(tempDirectory, "canvas-token.txt", "canvas-token");
    File gradeBookFile = writeGradeBook(tempDirectory);
    File inputCsv = writeCsv(tempDirectory);
    Path outputCsv = tempDirectory.toPath().resolve("renamed.csv");
    List<String> methods = new ArrayList<>();

    HttpServer server = createServer((exchange, ignored) -> {
      methods.add(exchange.getRequestMethod());
      respond(exchange, 200, """
        [{"id":42,"name":"The Joy of Coding","term":{"name":"Winter 2027"}}]
        """);
    });

    try {
      new RenameEngagementQuizzes(HttpClient.newHttpClient(), canvasBaseUri(server)).run(new String[] {
        tokenFile.getAbsolutePath(), gradeBookFile.getAbsolutePath(), inputCsv.getAbsolutePath(), outputCsv.toString()
      }, new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));

      String csv = Files.readString(outputCsv);
      assertEquals(21, csv.lines().count());
      assertThat(csv, containsString("\"2027-01-11 Preparation\",\"Preparation for Session 3\",\"1003\",\"2003\",\"DRY_RUN\""));
      assertThat(methods, equalTo(List.of("GET")));
    } finally {
      server.stop(0);
    }
  }

  @Test
  void executeRenamesQuizAndAssignmentByStableIds(@TempDir File tempDirectory)
    throws IOException, InterruptedException {
    File tokenFile = writeFile(tempDirectory, "canvas-token.txt", "canvas-token");
    File gradeBookFile = writeGradeBook(tempDirectory);
    File inputCsv = writeCsv(tempDirectory);
    Path outputCsv = tempDirectory.toPath().resolve("renamed.csv");
    List<String> methods = new ArrayList<>();
    List<String> paths = new ArrayList<>();
    List<String> bodies = new ArrayList<>();

    HttpServer server = createServer((exchange, ignored) -> {
      methods.add(exchange.getRequestMethod());
      paths.add(exchange.getRequestURI().getPath());
      if ("PUT".equals(exchange.getRequestMethod())) {
        bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
      }
      respond(exchange, 200, "{}");
    });
    server.createContext("/api/v1/courses", exchange -> {
      try {
        methods.add(exchange.getRequestMethod());
        paths.add(exchange.getRequestURI().getPath());
        if ("GET".equals(exchange.getRequestMethod())) {
          respond(exchange, 200, """
            [{"id":42,"name":"The Joy of Coding","term":{"name":"Winter 2027"}}]
            """);
        } else {
          bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          respond(exchange, 200, "{}");
        }
      } finally {
        exchange.close();
      }
    });

    try {
      new RenameEngagementQuizzes(HttpClient.newHttpClient(), canvasBaseUri(server)).run(new String[] {
        tokenFile.getAbsolutePath(), gradeBookFile.getAbsolutePath(), inputCsv.getAbsolutePath(),
        outputCsv.toString(), "--execute"
      }, new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));

      String csv = Files.readString(outputCsv);
      assertThat(methods.get(0), equalTo("GET"));
      assertThat(paths, hasItem("/api/v1/courses/42/quizzes/1001"));
      assertThat(paths, hasItem("/api/v1/courses/42/assignments/2001"));
      assertThat(bodies, hasItem(containsString("quiz%5Btitle%5D=Preparation+for+Session+1")));
      assertThat(bodies, hasItem(containsString("assignment%5Bname%5D=Feedback+on+Session+19")));
      assertThat(csv, containsString("\"2027-03-08 Presence\",\"Feedback on Session 19\",\"1020\",\"2020\",\"RENAMED\""));
    } finally {
      server.stop(0);
    }
  }

  private static File writeGradeBook(File directory) throws IOException {
    StringBuilder assignments = new StringBuilder();
    String[] dates = {
      "2027-01-04", "2027-01-11", "2027-01-13", "2027-01-25", "2027-02-01",
      "2027-02-08", "2027-02-15", "2027-02-22", "2027-03-01", "2027-03-08"
    };
    int[] sessions = { 1, 3, 4, 7, 9, 11, 13, 15, 17, 19 };
    for (int i = 0; i < dates.length; i++) {
      assignments.append("""
        <assignment type="ENGAGEMENT">
        <name>Preparation for Session %d</name>
        <points>0.5</points>
        <due-date>%sT17:35:00</due-date>
        </assignment>
        <assignment type="ENGAGEMENT">
        <name>Feedback on Session %d</name>
        <points>0.5</points>
        <due-date>%sT19:15:00</due-date>
        </assignment>
        """.formatted(sessions[i], dates[i], sessions[i], dates[i]));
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

  private static File writeCsv(File directory) throws IOException {
    StringBuilder rows = new StringBuilder("assignment_name,quiz_id,assignment_id,status,due_at,unlock_at\n");
    String[] dates = {
      "2027-01-04", "2027-01-11", "2027-01-13", "2027-01-25", "2027-02-01",
      "2027-02-08", "2027-02-15", "2027-02-22", "2027-03-01", "2027-03-08"
    };
    for (int i = 0; i < dates.length * 2; i++) {
      String purpose = i % 2 == 0 ? "Preparation" : "Presence";
      rows.append(dates[i / 2]).append(' ').append(purpose).append(',')
        .append(1001 + i).append(',').append(2001 + i).append(",CREATED,,\n");
    }
    return writeFile(directory, "engagement-quizzes.csv", rows.toString());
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
