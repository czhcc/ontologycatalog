package io.ontologycatalog;

import static io.ontologycatalog.GenerationMetadata.*;
import static io.ontologycatalog.OntologyDerivation.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class OntologyDerivationTest {
  private final Model empty = new Model("test", null, List.of(), List.of());

  private static Column key(String name) {
    return new Column(name, "text", true, null, "STRING");
  }

  private static Column text(String name) {
    return new Column(name, "text", false, "业务编码", "STRING");
  }

  private static Table simple(String name, Column... fields) {
    return new Table(name, "人员", List.of(fields), List.of(), List.of());
  }

  @Test
  void namesAndComments() {
    assertEquals("order_category", singular("order_categories"));
    assertEquals("child", singular("children"));
    assertEquals("status", singular("status"));
    var tables = List.of(simple("a.people", key("person_id"), text("full_name")));
    var draft = GenerationDraft.build(empty, tables, analyze(tables, empty));
    var person = draft.model().object("Person");
    assertEquals("personId", person.key());
    assertEquals("人员", person.notes().description());
    assertEquals("业务编码", person.property("fullName").notes().description());
    assertTrue(empty.objects().isEmpty());
  }

  @Test
  void physicalConstraintWinsOverSpellingAndRequiresTheReferencedKey() {
    var parent =
        new Table(
            "a.people",
            null,
            List.of(key("id"), key("alternate")),
            List.of(new Index("pk", true, true, false, List.of("id"))),
            List.of());
    var child =
        new Table(
            "a.contracts",
            null,
            List.of(key("id"), text("project_id")),
            List.of(),
            List.of(new Foreign("owner", List.of("project_id"), "a.people", List.of("id"))));
    var tables = List.of(child, parent, simple("a.projects", key("id")));
    var plans = analyze(tables, empty);
    var candidate = plans.getFirst().columns().getLast();
    assertTrue(candidate.enabled());
    assertEquals("HIGH", candidate.confidence());
    assertEquals(
        "Person", GenerationDraft.build(empty, tables, plans).model().links().getFirst().to());
    var p = plans.get(1);
    plans.set(
        1,
        new Plan(
            p.table(),
            p.role(),
            p.name(),
            p.label(),
            "alternate",
            p.mergeInto(),
            p.left(),
            p.right(),
            p.connect(),
            p.link(),
            p.columns(),
            p.confidence(),
            p.reason(),
            p.details()));
    assertThrows(IllegalArgumentException.class, () -> GenerationDraft.build(empty, tables, plans));
    assertNull(
        analyze(List.of(child, tables.getLast()), empty).getFirst().columns().getLast().target());
  }

  @Test
  void neverGuessAmbiguousOrMismatchedKeys() {
    var tables =
        List.of(
            simple("hr.people", key("id")),
            simple("sales.people", key("id")),
            simple(
                "a.orders",
                key("id"),
                text("person_id"),
                new Column("project_id", "int4", false, null, "INT")),
            simple("a.projects", key("id")));
    var plans = analyze(tables, empty);
    assertEquals("HrPerson", plans.getFirst().name());
    assertEquals("SalesPerson", plans.get(1).name());
    for (var c : plans.get(2).columns()) {
      assertNull(c.target());
      assertFalse(c.enabled());
    }
  }

  @Test
  void compositeForeignKeyCannotBecomeTwoSingleLinks() {
    var t =
        new Table(
            "a.team",
            null,
            List.of(text("person_id"), text("dept_id")),
            List.of(new Index("pk", true, true, false, List.of("person_id", "dept_id"))),
            List.of(
                new Foreign(
                    "pair", List.of("person_id", "dept_id"), "a.people", List.of("id", "dept"))));
    var plan =
        analyze(
                List.of(t, simple("a.people", key("id")), simple("a.departments", key("id"))),
                empty)
            .getFirst();
    assertEquals(Role.SKIP, plan.role());
    assertTrue(plan.columns().stream().allMatch(f -> f.target() == null && !f.enabled()));
  }

  @Test
  void incrementalReferenceDoesNotImportUnselectedTables() {
    var original = List.of(simple("a.people", key("id")));
    var model = GenerationDraft.build(empty, original, analyze(original, empty)).model();
    var people = simple("a.people", key("id"), text("new_attribute"));
    var contracts =
        new Table(
            "a.contracts",
            null,
            List.of(key("id"), text("signer")),
            List.of(),
            List.of(new Foreign("fk_signer", List.of("signer"), "a.people", List.of("id"))));
    var available = List.of(people, contracts, simple("b.people", key("id")));
    var plans = analyze(List.of(contracts), model, available);
    assertEquals(1, plans.size());
    var draft = GenerationDraft.build(model, available, plans);
    assertEquals(2, draft.model().objects().size());
    assertEquals("Person", draft.model().links().getFirst().to());
    assertTrue(draft.model().object("Person").properties().isEmpty());
  }
}
