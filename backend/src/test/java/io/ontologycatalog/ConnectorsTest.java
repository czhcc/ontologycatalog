package io.ontologycatalog;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class ConnectorsTest {
  @Test
  void markdownKeepsFencedExamplesAndRecognizesAssets() {
    FieldCatalog pg = () -> List.of(new Postgres.Field("hr.people", "id", "text", true, null));
    var connector = new Connectors(null, pg);
    var source =
        new KnowledgeSources.Source(
            UUID.randomUUID(), "hr", null, "MARKDOWN", null, "https://example.org", true, 1L, 0L);
    var items =
        connector.preview(
            source,
            List.of(
                new Connectors.File(
                    "test doc.md",
                    "# 手册\n## 规则\n关联 hr.people。\n~~~\n## 保留为代码\n~~~\n## 规则\n同名章节",
                    null)));
    assertEquals(2, items.size());
    assertTrue(items.getFirst().body().contains("## 保留为代码"));
    assertNotEquals(items.getFirst().externalId(), items.getLast().externalId());
    assertEquals(List.of("hr.people"), items.getFirst().tables());
    assertEquals("https://example.org/test%20doc.md", items.getFirst().url());
  }

  @Test
  void csvHandlesQuotedFieldsAndMalformedInput() {
    var records = Connectors.csv("term,definition\n员工,\"a,b\n\"\"c\"\"\"\n");
    assertEquals(List.of("员工", "a,b\n\"c\""), records.getLast());
    assertThrows(IllegalArgumentException.class, () -> Connectors.csv("a,\"b"));
    assertThrows(IllegalArgumentException.class, () -> Connectors.csv("a,\"b\"c"));
  }

  @Test
  void previewRejectsAmbiguousKeys() {
    var c = new Connectors(null, List::of);
    var s =
        new KnowledgeSources.Source(
            UUID.randomUUID(), "test", null, "CSV_GLOSSARY", null, null, true, 1L, 0L);
    assertThrows(
        IllegalArgumentException.class,
        () ->
            c.preview(
                s,
                List.of(new Connectors.File("terms.csv", "term,definition\n人,定义1\n人,定义2", null))));
  }
}
