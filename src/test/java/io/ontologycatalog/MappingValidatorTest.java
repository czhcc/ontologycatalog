package io.ontologycatalog;

import static io.ontologycatalog.Model.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MappingValidatorTest {
  private MappingValidator rules;
  private final Source source = new Source("hr.people", "id");
  private final Property name = new Property("name", "姓名", "STRING", "hr.people", "name");

  @BeforeEach
  void setup() {
    rules =
        new MappingValidator(
            () ->
                List.of(
                    new Postgres.Field("hr.people", "id", "text", true, null),
                    new Postgres.Field("hr.people", "name", "text", false, null),
                    new Postgres.Field("hr.other", "id", "int8", true, null)));
  }

  private Model model(List<Source> sources, Property... properties) {
    return new Model(
        "hr",
        "test",
        List.of(new ObjectType("Person", "人员", "id", "id", sources, List.of(properties))),
        List.of());
  }

  @Test
  void valid() {
    rules.check(model(List.of(source), name));
  }

  @Test
  void rejectsOverlappingProperties() {
    assertThrows(
        IllegalArgumentException.class, () -> rules.check(model(List.of(source), name, name)));
  }

  @Test
  void rejectsUnmappedColumn() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            rules.check(
                model(
                    List.of(source), new Property("job", "职务", "STRING", "hr.people", "missing"))));
  }

  @Test
  void rejectsWrongDatatype() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            rules.check(
                model(List.of(source), new Property("age", "年龄", "INT", "hr.people", "name"))));
  }

  @Test
  void rejectsNonUniqueAndIncompatibleKeys() {
    assertThrows(
        IllegalArgumentException.class,
        () -> rules.check(model(List.of(new Source("hr.people", "name")))));
    assertThrows(
        IllegalArgumentException.class,
        () -> rules.check(model(List.of(source, new Source("hr.other", "id")))));
  }

  @Test
  void escapesIdentifiers() {
    assertEquals("\"a\"\"b\"", Postgres.quote("a\"b"));
  }
}
