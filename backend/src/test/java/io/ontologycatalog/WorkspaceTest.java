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

  @BeforeEach
  void authenticate() {
    Access.scope.set(context.getBean(Visibility.class).load("admin"));
  }

  @AfterEach
  void cleanup() {
    Access.scope.remove();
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

  @Test
  void snippetLifecycleAndRetryCounts() {
    var sources = context.getBean(KnowledgeSources.class);
    var sync = context.getBean(SyncRepository.class);
    var s =
        sources.save(
            null,
            new KnowledgeSources.Source(null, "来源", null, "API", null, null, true, null, null));
    var source = s.id();
    var run = sync.start(source, s.revision());
    var first = new Connectors.Item("item", "人事", "人员信息", null, null, null, null, null);
    var items = List.of(first);
    assertEquals("CREATED", sync.merge(source, run.runId(), items).getFirst().outcome());
    assertEquals("UNCHANGED", sync.merge(source, run.runId(), items).getFirst().outcome());
    assertEquals(1, sync.finish(source, run.runId(), false, false).created());
    var next = sync.start(source, s.revision());
    var bad = new Connectors.Item("item", "人事", "", null, null, null, null, null);
    assertEquals("FAILED", sync.merge(source, next.runId(), List.of(bad)).getFirst().outcome());
    assertEquals(1, sync.errors(next.id()).size());
    sync.merge(source, next.runId(), items);
    assertTrue(sync.errors(next.id()).isEmpty());
    assertEquals("FINISHED", sync.finish(source, next.runId(), false, false).state());
    assertTrue(
        db.queryForObject(
                "select count(*) from uc_knowledge_terms where snippet_ref is not null",
                Integer.class)
            > 0);
    sources.delete(source, s.revision());
    assertEquals(
        0,
        db.queryForObject(
            "select count(*) from uc_knowledge_terms where snippet_ref is not null",
            Integer.class));
  }

  @Test
  void idleRunsCannotDropRecordsOrMerge() {
    var sources = context.getBean(KnowledgeSources.class);
    var sync = context.getBean(SyncRepository.class);
    var s =
        sources.save(
            null,
            new KnowledgeSources.Source(null, "过期", null, "API", null, null, true, null, null));
    var run = sync.start(s.id(), s.revision());
    db.update(
        "update uc_knowledge_sync_runs set create_time=? where id=?",
        new java.sql.Timestamp(0),
        run.id());
    assertThrows(Catalog.Conflict.class, () -> sync.finish(s.id(), run.runId(), true, false));
    assertEquals(
        "EXPIRED",
        sync.list().stream()
            .filter(r -> r.id().equals(run.id()))
            .findFirst()
            .orElseThrow()
            .state());
    sources.delete(s.id(), s.revision());
  }

  @Test
  void expiredCredentialIsRejectedByTheRealTransport() throws Exception {
    var accounts = context.getBean(Accounts.class);
    var token = accounts.token(new Accounts.Token("admin", "expiry", 1));
    var port = context.getEnvironment().getProperty("local.server.port");
    var client = java.net.http.HttpClient.newHttpClient();
    var request =
        java.net.http.HttpRequest.newBuilder(
                java.net.URI.create("http://127.0.0.1:" + port + "/api/mcp/ontology"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + token.get("token"))
            .POST(
                java.net.http.HttpRequest.BodyPublishers.ofString(
                    """
                    {"jsonrpc":"2.0","id":1,"method":"ping"}
                    """))
            .build();
    assertEquals(
        200,
        client.send(request, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode());
    db.update(
        "update oc_api_token set expires_at=? where id=?",
        java.time.OffsetDateTime.now().minusSeconds(10),
        UUID.fromString(token.get("id")));
    assertEquals(
        401,
        client.send(request, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode());
  }

  @Test
  void toolContractRejectsBadArguments() {
    var tools = new OntologyTools();
    var json = context.getBean(ObjectMapper.class);
    assertEquals(9, tools.list().size());
    assertNotNull(tools.validationError("ontology_get_object", json.readTree("{}")));
    assertNotNull(
        tools.validationError(
            "ontology_search",
            json.readTree(
                """
                {"search_query":"n","max_results":11}
                """)));
    assertNotNull(
        tools.validationError(
            "ontology_create_page",
            json.readTree(
                """
                {"title":"Draft","content":"body","domain":"hr","publish":true}
                """)));
    assertNull(
        tools.validationError(
            "ontology_query_objects",
            json.readTree(
                """
{"domain":"hr","object_type":"Person","filters":[{"property":"name","operator":"EQ","value":"abc"}]}
""")));
  }
}
