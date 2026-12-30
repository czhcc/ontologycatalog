package io.ontologycatalog;

import static io.ontologycatalog.GenerationMetadata.*;
import static io.ontologycatalog.Model.*;
import static io.ontologycatalog.OntologyDerivation.*;

import java.util.*;

/** Compose on a copy, matching by physical lineage rather than user-editable API names. */
final class GenerationDraft {
  record Change(String kind, String name, String source) {}

  record Preview(Model model, List<Change> changes, List<String> warnings) {}

  private final List<ObjectType> objects = new ArrayList<>();
  private final List<Link> links = new ArrayList<>();
  private final Map<String, ObjectType> owners = new HashMap<>();
  private final Set<String> ambiguous = new HashSet<>();
  private final Map<String, Table> metadata = new LinkedHashMap<>();
  private final List<Change> changes = new ArrayList<>();
  private final List<String> warnings = new ArrayList<>();

  private GenerationDraft(Model old, List<Table> tables) {
    for (var t : tables) metadata.put(t.table(), t);
    for (ObjectType o : old.objects()) {
      var copy =
          new ObjectType(
              o.name(),
              o.label(),
              o.key(),
              o.title(),
              new ArrayList<>(o.sources()),
              new ArrayList<>(o.properties()),
              o.id(),
              o.notes());
      objects.add(copy);
      for (Source s : o.sources())
        if (owners.put(s.table(), copy) != null) ambiguous.add(s.table());
    }
    links.addAll(old.links());
  }

  static Preview build(Model old, List<Table> tables, List<Plan> plans) {
    GenerationDraft draft = new GenerationDraft(old, tables);
    require(plans != null && !plans.isEmpty(), "请选择数据表");
    Set<String> seen = new HashSet<>();
    for (var plan : plans) {
      require(
          plan != null && plan.role() != null && plan.table() != null && seen.add(plan.table()),
          "重复或无效表配置");
      Table t = draft.table(plan.table());
      if (plan.role() == Role.SKIP) continue;
      require(plan.columns() != null && !plan.columns().isEmpty(), "缺少字段设置 " + plan.table());
      Set<String> columns = new HashSet<>();
      for (var f : plan.columns()) {
        require(f != null && f.column() != null && columns.add(f.column()), "字段配置无效或重复");
        t.field(f.column());
      }
      require(!draft.ambiguous.contains(plan.table()), "存在多条对象映射，请在对象编辑器中手工调整 " + plan.table());
      draft.object(plan, t);
    }
    for (Plan p : plans) if (p.role() == Role.MERGE) draft.merge(p);
    for (Plan p : plans) if (p.role() != Role.SKIP && p.role() != Role.JOIN) draft.properties(p);
    for (Plan p : plans)
      if (p.role() != Role.SKIP && p.role() != Role.JOIN)
        for (FieldPlan f : p.columns())
          if (p.role() != Role.LOGICAL && f.enabled() && !p.key().equals(f.column()))
            draft.foreign(p, f);
    for (Plan p : plans)
      if ((p.role() == Role.JOIN || p.role() == Role.EDGE || p.role() == Role.EXISTING)
          && p.connect()) draft.association(p);
    return new Preview(
        new Model(
            old.domain(),
            old.description(),
            draft.objects,
            draft.links,
            old.subtitle(),
            old.tagKey(),
            old.iconName(),
            old.iconColor()),
        draft.changes,
        draft.warnings);
  }

  Table table(String path) {
    require(metadata.containsKey(path), "业务表不可读或已移除 " + path);
    return metadata.get(path);
  }

  private ObjectType owner(String table) {
    require(owners.containsKey(table) && !ambiguous.contains(table), "请选择唯一的对象目标 " + table);
    return owners.get(table);
  }

  private static Notes description(String note) {
    if (note == null || note.isBlank()) return null;
    return new Notes(note, null, null, List.of(), List.of(), null);
  }

  private void object(Plan p, Table t) {
    String path = p.table();
    if (p.role() == Role.JOIN) {
      require(!owners.containsKey(path), "已有对象来源不能直接改为中间表 " + path);
      if (!p.connect()) warnings.add(path + " 未勾选中间表关系，已跳过");
      return;
    }
    boolean logical = p.role() == Role.LOGICAL;
    if (logical) {
      require(!owners.containsKey(path), "已绑定的来源不能改为逻辑对象");
      warnings.add(path + " 只生成逻辑对象，未绑定业务表，无法查询实例");
    } else require(t.field(p.key()).key(), "缺少可用的非空唯一键 " + path);
    if (p.role() == Role.MERGE) return;
    if (owners.containsKey(path)) {
      var old = owner(path);
      require(old.sources().contains(new Source(path, p.key())), "已有对象的主键不可自动替换 " + path);
      return;
    }
    require(p.role() != Role.EXISTING, "未找到原对象 " + path);
    require(links.stream().noneMatch(l -> path.equals(l.table())), "该表已作为中间表使用 " + path);
    MappingValidator.api(p.name());
    String keyName = logical ? "objectId" : field(p, p.key()).name();
    String title = keyName;
    var details = p.details();
    if (details != null && details.titleColumn() != null) {
      for (var f : p.columns())
        if (f.column().equals(details.titleColumn())
            && f.include()
            && t.field(f.column()).logical() != null) title = f.name();
    }
    require(!MappingValidator.blank(keyName), "请指定主键属性名");
    var o =
        new ObjectType(
            p.name(),
            p.label(),
            keyName,
            title,
            logical ? new ArrayList<>() : new ArrayList<>(List.of(new Source(path, p.key()))),
            new ArrayList<>(),
            null,
            description(details == null ? t.comment() : details.description()));
    objects.add(o);
    owners.put(path, o);
    changes.add(new Change("对象", o.name(), logical ? "逻辑对象" : path + "." + p.key()));
  }

  private void merge(Plan p) {
    require(!p.table().equals(p.mergeInto()), "不能合并到自身");
    ObjectType obj = owner(p.mergeInto());
    require(!obj.sources().isEmpty(), "不能合并到逻辑对象");
    if (owners.containsKey(p.table())) {
      require(
          owner(p.table()) == obj && obj.sources().contains(new Source(p.table(), p.key())),
          "该表已绑定至其他来源，不可自动迁移");
      return;
    }
    require(links.stream().noneMatch(l -> p.table().equals(l.table())), "已绑定的中间表不可自动迁移");
    obj.sources().add(new Source(p.table(), p.key()));
    owners.put(p.table(), obj);
    changes.add(new Change("合并来源", obj.name(), p.table() + "." + p.key()));
  }

  private void properties(Plan p) {
    var obj = owner(p.table());
    for (var f : p.columns()) {
      if (p.role() != Role.LOGICAL && f.column().equals(p.key())) continue;
      Column c = table(p.table()).field(f.column());
      if (c.logical() == null) {
        warnings.add("跳过不支持的类型 " + p.table() + "." + c.column() + " (" + c.type() + ")");
        continue;
      }
      if (!f.include() || mapped(obj, p, f) != null) continue;
      MappingValidator.api(f.name());
      obj.properties()
          .add(
              new Property(
                  f.name(),
                  f.label(),
                  c.logical(),
                  p.role() == Role.LOGICAL ? null : p.table(),
                  p.role() == Role.LOGICAL ? null : c.column(),
                  null,
                  description(
                      p.details() == null || p.details().descriptions() == null
                          ? c.comment()
                          : p.details().descriptions().get(c.column()))));
      changes.add(new Change("属性", obj.name() + "." + f.name(), p.table() + "." + c.column()));
    }
  }

  private static Property mapped(ObjectType o, Plan p, FieldPlan f) {
    return o.properties().stream()
        .filter(prop -> p.table().equals(prop.table()) && f.column().equals(prop.column()))
        .findFirst()
        .orElse(null);
  }

  private static FieldPlan field(Plan p, String column) {
    return p.columns().stream()
        .filter(c -> c.column().equals(column))
        .findFirst()
        .orElseThrow(() -> invalid("请选择字段 " + p.table() + "." + column));
  }

  // Even a compatible UNIQUE key may identify a different row than the referenced key.
  private ObjectType target(Plan p, FieldPlan f) {
    var to = owner(f.target());
    for (var fk : table(p.table()).foreignKeys()) {
      if (!fk.target().equals(f.target()) || !fk.columns().equals(List.of(f.column()))) continue;
      require(
          to.sources().contains(new Source(f.target(), fk.targetColumns().getFirst())),
          "目标对象键与数据库外键 " + fk.name() + " 不一致，请核对 " + f.target());
    }
    return to;
  }

  private void foreign(Plan p, FieldPlan f) {
    var from = owner(p.table());
    var to = target(p, f);
    var prop = mapped(from, p, f);
    require(prop != null, "关联字段需同时作为属性 " + f.column());
    if (links.stream()
        .anyMatch(
            l ->
                "FOREIGN_KEY".equals(l.method())
                    && from.name().equals(l.from())
                    && prop.name().equals(l.foreignProperty())
                    && to.name().equals(l.to()))) return;
    var names = f.link();
    require(names != null, "缺少外键关系设置");
    String card = table(p.table()).field(f.column()).key() ? "ONE_TO_ONE" : "MANY_TO_ONE";
    links.add(
        new Link(
            names.name(),
            names.inverse(),
            names.label(),
            from.name(),
            to.name(),
            "FOREIGN_KEY",
            card,
            prop.name(),
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null));
    changes.add(new Change("外键", names.name(), p.table() + "." + f.column() + " → " + to.name()));
  }

  private Link endpoint(Plan p, FieldPlan f) {
    var backing = owner(p.table());
    var prop = mapped(backing, p, f);
    require(prop != null, "请保留关联字段 " + f.column());
    var target = owner(f.target());
    return links.stream()
        .filter(
            l ->
                "FOREIGN_KEY".equals(l.method())
                    && backing.name().equals(l.from())
                    && target.name().equals(l.to())
                    && prop.name().equals(l.foreignProperty()))
        .findFirst()
        .orElseThrow(() -> invalid("请先确认关系对象的外键 " + f.column()));
  }

  private void association(Plan p) {
    FieldPlan a = field(p, p.left()), b = field(p, p.right());
    require(!a.column().equals(b.column()), "两个端点不可使用同一列");
    String from = target(p, a).name(), to = target(p, b).name();
    Names n = p.link();
    require(n != null, "缺少关联设置");
    boolean join = p.role() == Role.JOIN;
    String left = join ? p.left() : endpoint(p, a).name(),
        right = join ? p.right() : endpoint(p, b).name();
    String backing = join ? null : owner(p.table()).name();
    for (var l : links) {
      if (join
          ? !"JOIN_TABLE".equals(l.method()) || !p.table().equals(l.table())
          : !"OBJECT_BACKED".equals(l.method()) || !backing.equals(l.backing())) continue;
      String x = join ? l.sourceColumn() : l.sourceLink(),
          y = join ? l.targetColumn() : l.targetLink();
      if (left.equals(x) && right.equals(y) && from.equals(l.from()) && to.equals(l.to())
          || left.equals(y) && right.equals(x) && from.equals(l.to()) && to.equals(l.from()))
        return;
    }
    links.add(
        new Link(
            n.name(),
            n.inverse(),
            n.label(),
            from,
            to,
            join ? "JOIN_TABLE" : "OBJECT_BACKED",
            "MANY_TO_MANY",
            null,
            join ? p.table() : null,
            join ? left : null,
            join ? right : null,
            backing,
            join ? null : left,
            join ? null : right,
            null,
            null));
    changes.add(new Change(join ? "中间表" : "关系对象", n.name(), from + " → " + p.table() + " → " + to));
  }
}
