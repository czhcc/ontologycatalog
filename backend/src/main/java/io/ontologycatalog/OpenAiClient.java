package io.ontologycatalog;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Non-streaming OpenAI-compatible transport. Never forward keys through redirects or echo provider
 * errors.
 */
@Component
final class OpenAiClient {
  private final HttpClient http =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(10))
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();
  private final ObjectMapper json;
  private final Duration timeout;
  private static final int MAX_RESPONSE = 1024 * 1024;

  OpenAiClient(ObjectMapper json, @Value("${oc.model-timeout-seconds}") int seconds) {
    this.json = json;
    timeout = Duration.ofSeconds(Math.clamp(seconds, 1, 600));
  }

  String complete(ModelCatalog.Selection selected, String system, String input) {
    return complete(selected, system, input, new Usage());
  }

  static final class Usage {
    long tokens;
    int calls;

    void record(JsonNode r) {
      calls++;
      tokens += r.at("/usage/total_tokens").asLong(0);
    }
  }

  String complete(ModelCatalog.Selection selected, String system, String input, Usage usage) {
    Model.require(selected.profile().modelType() == ModelProfile.Type.CHAT, "智能建模需要对话模型");
    var body =
        Map.of(
            "model",
            selected.profile().modelName(),
            "stream",
            false,
            "messages",
            List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", input)));
    var reply = post(selected, "/chat/completions", body);
    usage.record(reply);
    var content = reply.at("/choices/0/message/content");
    if (!content.isString() || content.asString().isBlank()) throw failure("未收到有效的模型回复");
    return content.asString().strip();
  }

  int testEmbedding(ModelCatalog.Selection selected) {
    var profile = selected.profile();
    Model.require(profile.modelType() == ModelProfile.Type.EMBEDDING, "需要向量模型");
    var result =
        post(
            selected,
            "/embeddings",
            Map.of("model", profile.modelName(), "input", "向量模型连接测试", "encoding_format", "float"));
    return validateEmbedding(result, profile.dimensions());
  }

  static int validateEmbedding(JsonNode result, Integer expected) {
    var vector = result.at("/data/0/embedding");
    if (!vector.isArray() || vector.isEmpty()) throw failure("未收到有效的向量数组");
    for (var value : vector) {
      if (!value.isNumber() || !Double.isFinite(value.asDouble())) throw failure("向量包含无效数值");
    }
    if (expected != null && expected != vector.size())
      throw failure("向量维度不匹配，期望 " + expected + " 维，实际 " + vector.size() + " 维");
    return vector.size();
  }

  List<double[]> embeddings(ModelCatalog.Selection selected, List<String> input, Usage usage) {
    var p = selected.profile();
    Model.require(p.modelType() == ModelProfile.Type.EMBEDDING, "需要向量模型");
    var response =
        post(
            selected,
            "/embeddings",
            Map.of("model", p.modelName(), "input", input, "encoding_format", "float"));
    usage.record(response);
    var rows = response.path("data");
    if (!rows.isArray() || rows.size() != input.size()) throw failure("向量数量不匹配");
    int n = validateEmbedding(response, p.dimensions());
    double[][] result = new double[input.size()][];
    for (int i = 0; i < rows.size(); i++) {
      var row = rows.get(i);
      int k = row.path("index").asInt(i);
      var v = row.path("embedding");
      if (k < 0 || k >= rows.size() || result[k] != null || !v.isArray() || v.size() != n)
        throw failure("向量顺序或维度无效");
      double[] data = new double[n];
      double norm = 0;
      for (int j = 0; j < n; j++) {
        if (!v.get(j).isNumber()) throw failure("向量值无效");
        data[j] = v.get(j).asDouble();
        norm += data[j] * data[j];
      }
      if (!Double.isFinite(norm) || norm == 0) throw failure("向量长度无效");
      for (int j = 0; j < n; j++) data[j] /= Math.sqrt(norm);
      result[k] = data;
    }
    return Arrays.asList(result);
  }

  private JsonNode post(ModelCatalog.Selection selected, String path, Object body) {
    try {
      var request =
          HttpRequest.newBuilder(URI.create(selected.profile().baseUrl() + path))
              .timeout(timeout)
              .header("Content-Type", "application/json")
              .header("Authorization", "Bearer " + selected.key())
              .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
              .build();
      long start = System.nanoTime();
      var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
      try (var stream = response.body()) {
        if (response.statusCode() != 200)
          throw failure("模型服务返回 HTTP " + response.statusCode() + "，请检查模型配置");
        // The request timeout alone does not bound a stalled response body.
        var read =
            CompletableFuture.supplyAsync(
                () -> {
                  try {
                    return stream.readNBytes(MAX_RESPONSE + 1);
                  } catch (IOException e) {
                    throw new UncheckedIOException(e);
                  }
                });
        var bytes = read.get(timeout.toNanos() - (System.nanoTime() - start), TimeUnit.NANOSECONDS);
        if (bytes.length > MAX_RESPONSE) throw failure("模型回复超过 1 MiB，请减少选表数量");
        return json.readTree(bytes);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw failure("模型调用已中断");
    } catch (HttpTimeoutException | TimeoutException e) {
      throw failure("模型响应超时，请重试");
    } catch (Failure e) {
      throw e;
    } catch (Exception e) {
      throw failure("模型调用失败，请检查服务地址、密钥、网络与响应格式");
    }
  }

  static final class Failure extends RuntimeException {
    Failure(String message) {
      super(message);
    }
  }

  static Failure failure(String message) {
    return new Failure(message);
  }
}
