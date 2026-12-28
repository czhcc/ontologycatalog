package io.ontologycatalog;

import static io.ontologycatalog.Model.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class WorkspaceTest {
  static ConfigurableApplicationContext context;
  static Catalog catalog;
  static Workspace workspace;
  static JdbcTemplate db;

  @BeforeAll
  static void start() {
    context =
        new SpringApplicationBuilder(OntologyCatalog.class)
            .run(
                "--spring.profiles.active=local",
                "--server.port=0",
                "--oc.source.url=",
                "--spring.datasource.url=jdbc:h2:mem:workspace;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH",
                "--spring.datasource.username=sa",
                "--spring.datasource.password=");
    catalog = context.getBean(Catalog.class);
    workspace = context.getBean(Workspace.class);
    db = context.getBean(JdbcTemplate.class);
  }

  @AfterAll
  static void stop() {
    if (context != null) context.close();
  }

  private static Model read(String payload) {
    return context.getBean(ObjectMapper.class).readValue(payload, Model.class);
  }

  @Test
  void stableIdsAndIndependentKnowledge() {
    var model =
        read(
            """
  {"domain":"human","objects":[{"name":"Person","label":"人员"},{"name":"Team","label":"团队"}],"links":[]}
""");
    var first = catalog.save(model, 0, true).model();
    var team = first.objects().getLast();
    UUID person = first.objects().getFirst().id();
    var page =
        workspace.save(
            "human",
            0,
            true,
            new Workspace.Article(
                null,
                "有效人员",
                new Notes(
                    "说明",
                    "## 规则",
                    "editor",
                    List.of("worker", " worker "),
                    List.of(new Ref("RELATED_ASSETS", person, null, null)),
                    null)));
    assertEquals(List.of("worker"), page.page().notes().synonyms());
    var before = db.queryForMap("select * from uc_pages where id=?", team.id());
    String json = context.getBean(ObjectMapper.class).writeValueAsString(first);
    var renamed = catalog.save(read(json.replace("Person", "Individual")), 1, true).model();
    assertEquals(person, renamed.objects().getFirst().id());
    assertEquals(before, db.queryForMap("select * from uc_pages where id=?", team.id()));
    assertEquals(page, workspace.list("human", true).getFirst());
    assertThrows(
        IllegalArgumentException.class,
        () -> catalog.save(new Model("human", null, List.of(team), List.of()), 2, true));
    assertEquals(2, catalog.load("human", true, null).revision());
    assertThrows(Catalog.Conflict.class, () -> catalog.save(renamed, 1, true));
    assertEquals(1, context.getBean(PageSearch.class).search("human", "worker").size());
  }

  @Test
  void externalLogicalEndpointsCannotBeOrphaned() {
    var core =
        catalog
            .save(
                read(
                    """
                      {"domain":"base","objects":[{"name":"Team","label":"团队"}],"links":[]}
                    """),
                0,
                true)
            .model();
    String id = core.objects().getFirst().id().toString();
    var extension =
        read(
            """
  {"domain":"biz","objects":[{"name":"Person","label":"人员"}],
    "links":[{"name":"team","inverse":"members","from":"Person","to":"@%s","label":"参加"}]}
"""
                .formatted(id));
    var online = catalog.save(extension, 0, true);
    assertTrue(
        KnowledgeTurtle.export(online)
            .contains("rdfs:range <urn:ontologycatalog:pages:" + id + ">"));
    assertThrows(IllegalArgumentException.class, () -> workspace.deleteDomain("base", 1, true));
    assertEquals(1, catalog.load("base", true, null).revision());
    workspace.deleteDomain("biz", 1, true);
    workspace.deleteDomain("base", 1, true);
    assertThrows(Catalog.Missing.class, () -> catalog.load("base", false, null));
  }

  @Test
  void draftNeverReplacesPublishedPage() {
    catalog.save(new Model("policy", null, List.of(), List.of()), 0, true);
    var page = workspace.save("policy", 0, false, new Workspace.Article(null, "口径", null));
    assertTrue(workspace.list("policy", true).isEmpty());
    var published = workspace.save("policy", 1, true, page.page());
    workspace.save("policy", 2, false, new Workspace.Article(page.page().id(), "新口径", null));
    assertEquals(published, workspace.list("policy", true).getFirst());
    assertThrows(Catalog.Conflict.class, () -> workspace.deletePage("policy", page.page().id(), 2));
  }
}
