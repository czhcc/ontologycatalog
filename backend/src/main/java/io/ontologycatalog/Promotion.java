package io.ontologycatalog;

import static io.ontologycatalog.MappingValidator.blank;
import static io.ontologycatalog.Model.*;

import io.ontologycatalog.KnowledgeSearch.Hit;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

// UC's SnippetPromotion flow, extended to typed model drafts and durable provenance.
@RestController
@RequestMapping("/api/knowledge")
class Promotion {
  private final KnowledgeSearch search;
  private final KnowledgeSources sources;
  private final Workspace workspace;
  private final Catalog catalog;
  private final JdbcTemplate db;
  private final ObjectMapper json;

  Promotion(
      KnowledgeSearch search,
      KnowledgeSources sources,
      Workspace workspace,
      Catalog catalog,
      JdbcTemplate db,
      ObjectMapper json) {
    this.search = search;
    this.sources = sources;
    this.workspace = workspace;
    this.catalog = catalog;
    this.db = db;
    this.json = json;
  }

  record Input(String domain, UUID target, Long expected, String title, String body) {}

  record Result(UUID target, long revision) {}

  record Origin(long revision, java.time.Instant created, Hit snapshot) {}

  @GetMapping("/origins/{id}")
  List<Origin> origins(@PathVariable UUID id) {
    return db.query(
        "select revision,created_at,snapshot from oc_snippet_promotions where target_id=? order by"
            + " created_at desc",
        (r, i) ->
            new Origin(
                r.getLong(1),
                r.getTimestamp(2).toInstant(),
                json.readValue(r.getString(3), Hit.class)),
        id);
  }

  private Notes append(Notes previous, Hit hit, String text) {
    var old = notes(previous);
    var refs = new LinkedHashSet<>(old.refs());
    if (!blank(hit.url())) refs.add(new Ref("SOURCE", null, hit.url(), null));
    for (String table : hit.tables()) refs.add(new Ref("RELATED_ASSETS", null, null, table));
    var synonyms = new LinkedHashSet<>(old.synonyms());
    synonyms.addAll(hit.synonyms());
    return new Notes(
        old.description(),
        blank(old.body()) ? text : old.body() + "\n\n" + text,
        old.owner(),
        List.copyOf(synonyms),
        List.copyOf(refs),
        old.axioms());
  }

  private Model change(Model m, UUID id, Hit hit, String text) {
    var objects = new ArrayList<ObjectType>();
    var links = new ArrayList<Link>();
    boolean found = false;
    for (var o : m.objects()) {
      var props = new ArrayList<Property>();
      for (var p : o.properties()) {
        if (id.equals(p.id())) {
          found = true;
          p =
              new Property(
                  p.name(),
                  p.label(),
                  p.type(),
                  p.table(),
                  p.column(),
                  p.id(),
                  append(p.notes(), hit, text));
        }
        props.add(p);
      }
      found |= id.equals(o.id());
      objects.add(
          new ObjectType(
              o.name(),
              o.label(),
              o.key(),
              o.title(),
              o.sources(),
              props,
              o.id(),
              id.equals(o.id()) ? append(o.notes(), hit, text) : o.notes()));
    }
    for (var l : m.links()) {
      if (id.equals(l.id())) {
        found = true;
        l =
            new Link(
                l.name(),
                l.inverse(),
                l.label(),
                l.from(),
                l.to(),
                l.method(),
                l.cardinality(),
                l.foreignProperty(),
                l.table(),
                l.sourceColumn(),
                l.targetColumn(),
                l.backing(),
                l.sourceLink(),
                l.targetLink(),
                l.id(),
                append(l.notes(), hit, text));
      }
      links.add(l);
    }
    require(found, "草稿中不存在目标对象、属性或关系");
    return new Model(
        m.domain(),
        m.description(),
        objects,
        links,
        m.subtitle(),
        m.tagKey(),
        m.iconName(),
        m.iconColor());
  }

  @Transactional
  @PostMapping("/snippets/{id}/promote")
  public Result promote(@PathVariable UUID id, @RequestBody Input input) {
    MappingValidator.domain(input.domain());
    sources.lock(search.snippet(id).sourceId());
    var hit = search.snippet(id);
    String body = blank(input.body()) ? hit.body() : input.body();
    UUID target = input.target();
    long revision;
    if (target == null) {
      var draft =
          workspace.save(
              input.domain(),
              0,
              false,
              new Workspace.Article(
                  null,
                  blank(input.title()) ? hit.title() : input.title(),
                  append(null, hit, body)));
      target = draft.page().id();
      db.update("update oc_page_owner set origin='PROMOTION' where page_id=?", target);
      revision = draft.revision();
    } else {
      var base = catalog.load(input.domain(), false, null);
      if (input.expected() == null || base.revision() != input.expected())
        throw new Catalog.Conflict();
      revision =
          catalog.save(change(base.model(), target, hit, body), input.expected(), false).revision();
    }
    db.update(
        """
insert into oc_snippet_promotions(id,source_id,source_name,external_id,content_hash,target_id,revision,snapshot)
values(?,?,?,?,?,?,?,?)
""",
        UUID.randomUUID(),
        hit.sourceId(),
        hit.source(),
        hit.externalId(),
        hit.hash(),
        target,
        revision,
        json.writeValueAsString(hit));
    return new Result(target, revision);
  }
}
