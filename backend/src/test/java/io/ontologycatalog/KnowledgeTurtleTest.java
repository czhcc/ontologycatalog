package io.ontologycatalog;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class KnowledgeTurtleTest {
  private Model example() throws Exception {
    try (var in = getClass().getResourceAsStream("/static/example.json")) {
      assertNotNull(in, "The packaged workbench must include the sample model");
      return new ObjectMapper().readValue(in, Model.class);
    }
  }

  @Test
  void exportsPublishedSchemaAndAllMappingMethods() throws Exception {
    String ttl = KnowledgeTurtle.export(new Catalog.Snapshot(7, true, example()));
    assertTrue(ttl.contains("oc:revision 7"));
    assertTrue(
        ttl.contains("uc:mapsToColumn <urn:ontologycatalog:hr:tables/hr.contact/columns/email>"));
    assertTrue(
        ttl.contains("oc:foreignProperty <urn:ontologycatalog:hr:properties/Person.deptId>"));
    assertTrue(
        ttl.contains(
            "oc:sourceColumn <urn:ontologycatalog:hr:tables/hr.members/columns/person_id>"));
    assertTrue(ttl.contains("oc:backingClass <urn:ontologycatalog:hr:classes/Employment>"));
    assertEquals(1, ttl.split("hr:tables/hr.people> a uc:Table", -1).length - 1);
  }

  @Test
  void escapesLiteralAndIdentifier() throws Exception {
    Model m = example();
    var o = m.objects().getFirst();
    var copy =
        new Model.ObjectType(
            o.name(),
            o.label(),
            o.key(),
            o.title(),
            java.util.List.of(new Model.Source("hr.a b", "id/1")),
            java.util.List.of());
    Model custom = new Model("test", "引号\"\n换行", java.util.List.of(copy), java.util.List.of());
    String ttl = KnowledgeTurtle.export(new Catalog.Snapshot(1, true, custom));
    assertTrue(ttl.contains("引号\\\"\\n换行"));
    assertTrue(ttl.contains("tables/hr.a%20b/columns/id%2F1>"));
  }
}
