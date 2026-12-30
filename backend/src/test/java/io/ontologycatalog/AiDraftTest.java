package io.ontologycatalog;

import static io.ontologycatalog.AiDraft.*;
import static io.ontologycatalog.Model.*;
import static org.junit.jupiter.api.Assertions.*;

import io.ontologycatalog.GenerationMetadata.Column;
import io.ontologycatalog.GenerationMetadata.Table;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AiDraftTest {
  private final Model base = new Model("hr", null, List.of(), List.of());
  private final Table staff = table("staff");
  private final Source source = new Source("staff", "id");
  private final Field logical = new Field("fullName", "姓名", "STRING", null, null);

  private Table table(String name) {
    return new Table(
        name,
        null,
        List.of(
            new Column("id", "text", true, null, "STRING"),
            new Column("full_name", "text", false, null, "STRING")),
        List.of(),
        List.of());
  }

  private Proposal plan(Field field, Source... sources) {
    return new Proposal(
        List.of(new Entity("Person", "员工", "id", null, List.of(sources), List.of(field))),
        List.of());
  }

  @Test
  void fillUniqueMappingAndAvoidGuessingAmbiguousColumns() {
    var unique = build(base, List.of(staff), plan(logical, source));
    assertEquals("full_name", unique.model().object("Person").property("fullName").column());
    assertEquals(1, unique.warnings().size());
    var ambiguous =
        build(
            base, List.of(staff, table("other")), plan(logical, source, new Source("other", "id")));
    assertNull(ambiguous.model().object("Person").property("fullName").column());
    assertTrue(ambiguous.warnings().getFirst().contains("逻辑属性"));
  }

  @Test
  void extendExistingLogicalPropertyPreservingIdentityAndAnnotations() {
    UUID id = UUID.randomUUID(), property = UUID.randomUUID();
    var notes = new Notes("人工说明", null, null, List.of(), List.of(), null);
    var original =
        new ObjectType(
            "Person",
            "人员",
            "id",
            "id",
            List.of(),
            List.of(new Property("fullName", "全名", "STRING", null, null, property, notes)),
            id,
            notes);
    var previous = new Model("hr", null, List.of(original), List.of());
    var mapped = plan(new Field("fullName", "姓名", "STRING", "staff", "full_name"), source);
    var next = build(previous, List.of(staff), mapped).model();
    var obj = next.object("Person");
    assertEquals(id, obj.id());
    assertEquals("人员", obj.label());
    assertEquals(notes, obj.notes());
    assertEquals(
        new Property("fullName", "全名", "STRING", "staff", "full_name", property, notes),
        obj.property("fullName"));
    assertNull(original.property("fullName").table());
    assertTrue(build(next, List.of(staff), mapped).changes().isEmpty());
    assertThrows(
        IllegalArgumentException.class,
        () ->
            build(
                next,
                List.of(staff),
                plan(new Field("fullName", "姓名", "STRING", "staff", "id"), source)));
  }

  @Test
  void rejectUnselectedOrInventedColumnsAndIncompatibleTypes() {
    assertThrows(
        IllegalArgumentException.class, () -> build(base, List.of(), plan(logical, source)));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            build(
                base,
                List.of(staff),
                plan(new Field("name", "姓名", "STRING", "staff", "fake"), source)));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            build(
                base,
                List.of(staff),
                plan(new Field("name", "姓名", "INT", "staff", "full_name"), source)));
    assertThrows(
        IllegalArgumentException.class,
        () -> build(base, List.of(staff), plan(logical, new Source("staff", "full_name"))));
  }

  @Test
  void encryptKeyAcrossRestartsAndBindToProfileAndEndpoint(@TempDir Path tmp) {
    var file = tmp.resolve("model.key").toString();
    var profile = new ModelProfile();
    profile.baseUrl = "https://example.invalid/v1";
    profile.encryptedKey = new ModelSecrets("", file).encrypt(profile, "fixture-key");
    assertFalse(profile.encryptedKey.contains("fixture-key"));
    var reopened = new ModelSecrets("", file);
    assertEquals("fixture-key", reopened.decrypt(profile));
    profile.baseUrl = "https://different.invalid/v1";
    assertThrows(IllegalArgumentException.class, () -> reopened.decrypt(profile));
  }
}
