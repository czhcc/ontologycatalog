package io.ontologycatalog;

import static io.ontologycatalog.GenerationMetadata.*;
import static io.ontologycatalog.OntologyDerivation.*;
import static io.ontologycatalog.SemanticCompiler.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class SemanticCompilerTest {
  final Model empty = new Model("test", null, List.of(), List.of());

  Column column(String id, boolean key) {
    return new Column(id, "text", key, null, "STRING");
  }

  Table table(String path, Column... fields) {
    return new Table(path, null, List.of(fields), List.of(), List.of());
  }

  State state(Table... tables) {
    var s = new State();
    s.schema = List.of(tables);
    s.options =
        new Options(
            s.schema.stream().map(Table::table).toList(),
            null,
            null,
            "",
            false,
            false,
            false,
            1000,
            true,
            true,
            true);
    for (var t : tables) {
      var attrs = new LinkedHashMap<String, Attribute>();
      for (var c : t.columns())
        attrs.put(c.column(), new Attribute(c.column(), "属性" + c.column(), "说明", "", null));
      s.terms.put(t.table(), new Term("Entity", "对象", "说明", "name", "", null, attrs));
    }
    return s;
  }

  List<Plan> build(State s) {
    return SemanticPlans.build(
        empty, s, OntologyDerivation.analyze(s.schema, empty), new SemanticEvidence());
  }

  @Test
  void compositeKeyNeverInventsAPhysicalSource() {
    var t =
        new Table(
            "s.items",
            null,
            List.of(column("orderId", false), column("line", false)),
            List.of(new Index("pk", true, true, false, List.of("orderId", "line"))),
            List.of());
    var s = state(t);
    var plans = build(s);
    assertEquals(Role.LOGICAL, plans.getFirst().role());
    assertTrue(plans.getFirst().reason().contains("复合"));
    var o = GenerationDraft.build(empty, s.schema, plans).model().objects().getFirst();
    assertTrue(o.sources().isEmpty());
    assertEquals(2, o.properties().size());
    assertNull(o.properties().getFirst().column());
  }

  @Test
  void duplicateModelNamesRemainDistinctAndTitlesResolveToProperties() {
    var s =
        state(
            table("hr.aa", column("id", true), column("name", false)),
            table("hr.bb", column("id", true), column("name", false)));
    var result = GenerationDraft.build(empty, s.schema, build(s)).model();
    assertEquals("name", result.object("Entity").title());
    assertEquals("对象2", result.object("Entity2").label());
    assertEquals("说明", result.object("Entity").property("name").notes().description());
  }

  @Test
  void declaredForeignKeyBeatsWrongModelTarget() {
    var source =
        new Table(
            "hr.staff",
            null,
            List.of(column("id", true), column("org", false)),
            List.of(),
            List.of(new Foreign("fk", List.of("org"), "hr.org", List.of("id"))));
    var s =
        state(source, table("hr.org", column("id", true)), table("hr.other", column("id", true)));
    s.terms
        .get("hr.staff")
        .attributes()
        .put("org", new Attribute("organizationId", "组织编号", "", "hr.other", null));
    var f = build(s).getFirst().columns().getLast();
    assertEquals("hr.org", f.target());
    assertTrue(f.enabled());
    assertEquals("HIGH", f.confidence());
  }

  @Test
  void staleTargetsCannotBeCreatedByTheModel() {
    var s = state(table("hr.staff", column("id", true), column("unit", false)));
    s.terms
        .get("hr.staff")
        .attributes()
        .put("unit", new Attribute("unitCode", "单位编码", "", "other.unselected", null));
    var f = build(s).getFirst().columns().getLast();
    assertNull(f.target());
    assertFalse(f.enabled());
    assertFalse(s.warnings.isEmpty());
  }

  @Test
  void crossTableConflictsAreKeptForReview() {
    var s = state(table("hr.first", column("id", true)), table("hr.second", column("id", true)));
    s.terms.replaceAll(
        (p, t) ->
            new Term(
                t.name(),
                t.label(),
                t.description(),
                "",
                p.equals("hr.first") ? "hr.second" : "hr.first",
                null,
                t.attributes()));
    assertTrue(build(s).stream().noneMatch(p -> p.role() == Role.MERGE));
    assertEquals(2, s.warnings.size());
  }

  @Test
  void vectorShortlistUsesCosineAndStableTieBreaks() {
    var e = new SemanticEvidence();
    e.add("query", "a");
    e.add("x", "a");
    e.add("y", "b");
    e.add("z", "a");
    e.embed(
        batch -> {
          assertEquals(List.of("a", "b"), batch);
          return List.of(new double[] {1, 0}, new double[] {0, 1});
        });
    var top = e.nearest("query", Map.of("x", "B", "z", "A", "y", "C"), 2);
    assertEquals(List.of("A", "B"), top.stream().map(SemanticEvidence.Match::name).toList());
    assertThrows(
        OpenAiClient.Failure.class, () -> SemanticEvidence.cosine(new double[1], new double[2]));
  }
}
