package io.ontologycatalog;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class EmbeddingTest {
  private final ObjectMapper json = new ObjectMapper();

  @Test
  void actualAndExpectedDimensions() {
    var result = json.readTree("{\"data\":[{\"embedding\":[-0.25,0,1]}]}");
    assertEquals(3, OpenAiClient.validateEmbedding(result, null));
    assertEquals(3, OpenAiClient.validateEmbedding(result, 3));
    var failure =
        assertThrows(OpenAiClient.Failure.class, () -> OpenAiClient.validateEmbedding(result, 4));
    assertTrue(failure.getMessage().contains("实际 3 维"));
  }

  @Test
  void malformedVectorsCannotPassAsConnected() {
    for (String input :
        new String[] {"[]", "null", "[1,\"2\"]", "[1, null]", "[true]", "[[1]]", "[1e900]"}) {
      var result = json.readTree("{\"data\":[{\"embedding\":" + input + "}]}");
      assertThrows(OpenAiClient.Failure.class, () -> OpenAiClient.validateEmbedding(result, null));
    }
  }
}
