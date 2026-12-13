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

public class UpdateProjectPointsTest {

  @Test
  void dryRunReportsCurrentAndNewPointsWithoutPutting(@TempDir File tempDirectory)
    throws IOException, InterruptedException {
    File tokenFile = writeFile(tempDirectory, "canvas-token.txt", "canvas-token");
    File gradeBookFile = writeGradeBook(tempDirectory);
    Path outputCsv = tempDirectory.toPath().resolve("project-points.csv");
    List<String> methods = new ArrayList<>();

    HttpServer server = createServer((exchange, ignored) -> {
      methods.add(exchange.getRequestMethod());
      if (exchange.getRequestURI().getPath().equals("/api/v1/courses")) {
        respond(exchange, 200, """
          [{"id":42,"name":"The Joy of Coding","term":{"name":"Winter 2027"}}]
          """);
      } else {
        respond(exchange, 200, """
          [
            {"id":101,"name":"Project 1","points_possible":5.0},
            {"id":102,"name":"Project 2","points_possible":6.0},
            {"id":103,"name":"Project 3","points_possible":7.0},
            {"id":104,"name":"Project 4","points_possible":4.0},
            {"id":105,"name":"Project 5","points_possible":10.0},
            {"id":106,"name":"Project 6","points_possible":12.0}
          ]
          """);
      }
    });

    try {
      new UpdateProjectPoints(HttpClient.newHttpClient(), canvasBaseUri(server)).run(new String[] {
        tokenFile.getAbsolutePath(), gradeBookFile.getAbsolutePath(), outputCsv.toString()
      }, new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));

      String csv = Files.readString(outputCsv);
      assertEquals(7, csv.lines().count());
      assertThat(csv, containsString("\"Project6\",\"106\",\"12.0\",\"9.0\",\"DRY_RUN\""));
      assertThat(methods, equalTo(List.of("GET", "GET")));
    } finally {
      server.stop(0);
    }
  }

  @Test
  void executeUpdatesPointsByCanvasAssignmentId(@TempDir File tempDirectory)
    throws IOException, InterruptedException {
    File tokenFile = writeFile(tempDirectory, "canvas-token.txt", "canvas-token");
    File gradeBookFile = writeGradeBook(tempDirectory);
    Path outputCsv = tempDirectory.toPath().resolve("project-points.csv");
    List<String> paths = new ArrayList<>();
    List<String> bodies = new ArrayList<>();

    HttpServer server = createServer((exchange, ignored) -> {
      paths.add(exchange.getRequestURI().getPath());
      if ("PUT".equals(exchange.getRequestMethod())) {
        bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        respond(exchange, 200, "{}");
      } else if (exchange.getRequestURI().getPath().equals("/api/v1/courses")) {
        respond(exchange, 200, """
          [{"id":42,"name":"The Joy of Coding","term":{"name":"Winter 2027"}}]
          """);
      } else {
        respond(exchange, 200, """
          [
            {"id":101,"name":"Project 1","points_possible":5.0},
            {"id":102,"name":"Project 2","points_possible":6.0},
            {"id":103,"name":"Project 3","points_possible":7.0},
            {"id":104,"name":"Project 4","points_possible":4.0},
            {"id":105,"name":"Project 5","points_possible":10.0},
            {"id":106,"name":"Project 6","points_possible":12.0}
          ]
          """);
      }
    });

    try {
      new UpdateProjectPoints(HttpClient.newHttpClient(), canvasBaseUri(server)).run(new String[] {
        tokenFile.getAbsolutePath(), gradeBookFile.getAbsolutePath(), outputCsv.toString(), "--execute"
      }, new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));

      String csv = Files.readString(outputCsv);
      assertThat(paths, hasItem("/api/v1/courses/42/assignments/106"));
      assertThat(bodies, hasItem(containsString("assignment%5Bpoints_possible%5D=9.0")));
      assertThat(csv, containsString("\"Project1\",\"101\",\"5.0\",\"4.0\",\"UPDATED\""));
      assertThat(csv, containsString("\"Project6\",\"106\",\"12.0\",\"9.0\",\"UPDATED\""));
      assertEquals(6, bodies.size());
    } finally {
      server.stop(0);
    }
  }

  private static File writeGradeBook(File directory) throws IOException {
    return writeFile(directory, "winter2027.xml", """
      <!DOCTYPE gradebook PUBLIC "-//Joy of Coding at PSU//DTD Grade Book//EN"
        "http://www.cs.pdx.edu/~whitlock/dtds/gradebook.dtd">
      <gradebook>
      <name>Winter 2027</name>
      <assignments>
      <assignment project-type="APP_CLASSES" type="PROJECT"><name>Project1</name><points>4.0</points></assignment>
      <assignment project-type="TEXT_FILE" type="PROJECT"><name>Project2</name><points>5.0</points></assignment>
      <assignment project-type="PRETTY_PRINT" type="PROJECT"><name>Project3</name><points>5.0</points></assignment>
      <assignment project-type="AI_ASSISTED" type="PROJECT"><name>Project4</name><points>3.0</points></assignment>
      <assignment project-type="REST" type="PROJECT"><name>Project5</name><points>8.0</points></assignment>
      <assignment project-type="ANDROID" type="PROJECT"><name>Project6</name><points>9.0</points></assignment>
      </assignments>
      <students/>
      </gradebook>
      """);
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
