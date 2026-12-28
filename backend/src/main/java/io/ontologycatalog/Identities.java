package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
final class Identities {
  private final JdbcTemplate db;

  Identities(JdbcTemplate db) {
    this.db = db;
  }

  // Serialize first writes and reference checks in both H2 and PostgreSQL.
  void lock() {
    db.queryForObject("select id from oc_write_lock where id=1 for update", Integer.class);
  }

  void reserve(UUID domain, UUID id, String kind) {
    var owners =
        db.query(
            "select domain_id,kind from oc_identity where id=?",
            (r, i) -> domain.equals(r.getObject(1, UUID.class)) && kind.equals(r.getString(2)),
            id);
    if (owners.isEmpty())
      db.update("insert into oc_identity(id,domain_id,kind) values (?,?,?)", id, domain, kind);
    else require(owners.getFirst(), "标识已属于其他领域或类型");
  }

  // V1–V3 snapshots had no UUIDs. Reconstruct their exact published page IDs
  // without touching history. New writes allocate IDs only for new definitions.
  Model assign(UUID domain, Model source, Model previous, boolean legacy) {
    Map<String, UUID> byName = new HashMap<>();
    if (previous != null) {
      for (var o : previous.objects()) {
        byName.put("CLASS:" + o.name(), o.id());
        for (var p : o.properties()) byName.put("PROPERTY:" + o.name() + "." + p.name(), p.id());
      }
      for (var l : previous.links()) byName.put("RELATIONSHIP:" + l.name(), l.id());
    }
    Set<UUID> seen = new HashSet<>();
    class Resolve {
      UUID id(UUID given, String kind, String key) {
        String path = kind + ":" + key;
        UUID id = given == null ? byName.get(path) : given;
        if (id == null)
          id =
              legacy
                  ? UUID.nameUUIDFromBytes((domain + ":" + path).getBytes(StandardCharsets.UTF_8))
                  : UUID.randomUUID();
        if (!legacy) {
          require(seen.add(id), "模型中有重复 UUID");
          reserve(domain, id, kind);
        }
        return id;
      }
    }
    Resolve resolve = new Resolve();
    var objects = new ArrayList<ObjectType>();
    for (var o : source.objects()) {
      UUID oid = resolve.id(o.id(), "CLASS", o.name());
      var props = new ArrayList<Property>();
      for (var p : o.properties()) {
        props.add(
            new Property(
                p.name(),
                p.label(),
                p.type(),
                p.table(),
                p.column(),
                resolve.id(p.id(), "PROPERTY", o.name() + "." + p.name()),
                p.notes()));
      }
      objects.add(
          new ObjectType(
              o.name(), o.label(), o.key(), o.title(), o.sources(), props, oid, o.notes()));
    }
    var links =
        source.links().stream()
            .map(
                l ->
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
                        resolve.id(l.id(), "RELATIONSHIP", l.name()),
                        l.notes()))
            .toList();
    return new Model(
        source.domain(),
        source.description(),
        objects,
        links,
        source.subtitle(),
        source.tagKey(),
        source.iconName(),
        source.iconColor());
  }
}
