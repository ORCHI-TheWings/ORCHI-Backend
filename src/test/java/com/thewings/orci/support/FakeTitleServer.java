package com.thewings.orci.support;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/**
 * Stands in for the title recognition API of the AI server ({@code POST /v1/score-title}, AI
 * integration specification §5.7) on a free local port. It records what it receives and answers
 * what the test set with {@link #answer}.
 */
public final class FakeTitleServer implements AutoCloseable {

  /** Path of the API, the same as on the AI server. */
  public static final String PATH = "/v1/score-title";

  /**
   * One received request.
   *
   * @param authorization the {@code Authorization} header, or {@code null}
   * @param contentType the {@code Content-Type} header, or {@code null}
   * @param body the body bytes
   */
  public record Received(String authorization, String contentType, byte[] body) {}

  private record Answer(int status, String body, Duration delay) {}

  private final HttpServer server;
  private final List<Received> received = new CopyOnWriteArrayList<>();
  private volatile Answer answer = new Answer(200, titleJson("봄날의 기억"), Duration.ZERO);

  /** Starts the server on a free port of the loopback address. */
  public FakeTitleServer() {
    try {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
    server.setExecutor(Executors.newCachedThreadPool());
    server.createContext(
        PATH,
        exchange -> {
          byte[] body = exchange.getRequestBody().readAllBytes();
          received.add(
              new Received(
                  exchange.getRequestHeaders().getFirst("Authorization"),
                  exchange.getRequestHeaders().getFirst("Content-Type"),
                  body));
          Answer current = answer;
          try {
            Thread.sleep(current.delay().toMillis());
          } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
          }
          byte[] bytes = current.body().getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(current.status(), bytes.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
          }
        });
    server.start();
  }

  /** Returns the base address without a path, the value of {@code orci.title.endpoint}. */
  public String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  /** Sets the answer of the next requests. */
  public void answer(int status, String body) {
    answer = new Answer(status, body, Duration.ZERO);
  }

  /** Sets an answer that is sent only after {@code delay}. */
  public void answerAfter(Duration delay, int status, String body) {
    answer = new Answer(status, body, delay);
  }

  /** Returns the requests received since the start or the last {@link #reset}. */
  public List<Received> received() {
    return List.copyOf(received);
  }

  /** Forgets the received requests and goes back to answering a title. */
  public void reset() {
    received.clear();
    answer = new Answer(200, titleJson("봄날의 기억"), Duration.ZERO);
  }

  /** Returns the body the AI server sends for a title that was read; {@code \n} is escaped. */
  public static String titleJson(String title) {
    return "{\"title\":\""
        + title.replace("\n", "\\n")
        + "\",\"confidence\":91.0,\"boxes\":[[807,55,1188,125]],\"reason\":\"ok\"}";
  }

  /** Returns the body the AI server sends when no title was read, with its {@code reason}. */
  public static String noTitleJson(String reason) {
    return "{\"title\":null,\"confidence\":null,\"boxes\":[],\"reason\":\"" + reason + "\"}";
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
