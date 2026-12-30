package io.ontologycatalog;

import static io.ontologycatalog.Model.*;

import io.ontologycatalog.GenerationMetadata.Table;
import java.util.*;

/** The provider may propose additions, never a replacement model, UUIDs or publication flags. */
final class AiDraft {
  record Proposal(List<Entity> objects, List<Edge> links) {}

  record Entity(
      String name,
      String label,
      String key,
      String title,
      List<Source> sources,
      List<Field> properties) {}

  record Field(String name, String label, String type, String table, String column) {}

  record Edge(
      String name,
      String label,
      String inverse,
      String from,
      String to,
      String method,
      String cardinality,
      String foreignProperty,
      String table,
      String sourceColumn,
      String targetColumn) {}

  record Result(Model model, List<GenerationDraft.Change> changes, List<String> warnings) {}

  private final List<String> warnings = new ArrayList<>();
  private final Map<String, Table> tables = new HashMap<>();
  private final Map<String, ObjectType> objects = new LinkedHashMap<>();
  private final Map<String, String> owners = new HashMap<>();
  private final List<Link> links = new ArrayList<>();
  private final List<GenerationDraft.Change> changes = new ArrayList<>();

  private AiDraft(Model old, List<Table> selected) {
    for (var t : selected) tables.put(t.table(), t);
    for (var o : old.objects()) {
      require(objects.put(o.name(), o) == null, "请先处理草稿中重复的对象编码");
      for (var s : o.sources()) owners.merge(s.table(), o.name(), (a, b) -> "");
    }
    links.addAll(old.links());
  }

  static Result build(Model base, List<Table> selected, Proposal proposal) {
    require(
        proposal != null && proposal.objects() != null && proposal.links() != null,
        "模型回复缺少对象或关系列表");
    require(
        proposal.objects().size() <= 50 && proposal.links().size() <= 100,
        "一次最多生成 50 个对象和 100 个关系");
    var draft = new AiDraft(base, selected);
    Set<String> added = new HashSet<>();
    for (var entity : proposal.objects()) {
      require(entity != null && added.add(entity.name()), "模型返回空对象或重复对象编码");
      draft.addObject(entity);
    }
    for (var edge : proposal.links()) draft.addLink(edge);
    var model =
        new Model(
            base.domain(),
            base.description(),
            new ArrayList<>(draft.objects.values()),
            draft.links,
            base.subtitle(),
            base.tagKey(),
            base.iconName(),
            base.iconColor());
    return new Result(model, draft.changes, draft.warnings);
  }

  private Table table(String name) {
    require(tables.containsKey(name), "模型引用了未选择的业务表");
    return tables.get(name);
  }

  private void change(String kind, String name, String source) {
    changes.add(new GenerationDraft.Change(kind, name, source));
  }

  // Some providers omit the physical column. Only fill unique, type-compatible naming matches.
  private Field infer(String owner, Field field, List<Source> sources) {
    if (field.table() != null || field.column() != null || sources.isEmpty()) return field;
    var matches = new ArrayList<Source>();
    for (var source : sources) {
      var t = tables.get(source.table());
      if (t == null) continue;
      for (var c : t.columns()) {
        if (!source.column().equals(c.column())
            && c.logical() != null
            && (field.type() == null || c.logical().equals(field.type()))
            && field.name().replace("_", "").equalsIgnoreCase(c.column().replace("_", "")))
          matches.add(new Source(t.table(), c.column()));
      }
    }
    String path = owner + "." + field.name();
    if (matches.size() != 1) {
      warnings.add(path + " 缺少唯一来源，保留为逻辑属性，请核对映射");
      return field;
    }
    var src = matches.getFirst();
    warnings.add(path + " 已按名称和类型补全到 " + src.table() + "." + src.column() + "，请核对");
    return new Field(field.name(), field.label(), field.type(), src.table(), src.column());
  }

  private void addObject(Entity e) {
    MappingValidator.api(e.name());
    ObjectType old = objects.get(e.name());
    var sources = new ArrayList<Source>();
    var props = new LinkedHashMap<String, Property>();
    if (old != null) {
      sources.addAll(old.sources());
      for (var p : old.properties()) require(props.put(p.name(), p) == null, "请先处理草稿中重复的属性编码");
      require(e.key() == null || old.key().equals(e.key()), "不能更改已有对象主键 " + e.name());
    } else change("对象", e.name(), e.label());
    if (e.sources() != null)
      for (var src : e.sources()) {
        require(
            src != null && src.column() != null && table(src.table()).field(src.column()).key(),
            "模型选择的来源缺少可用主键");
        if (sources.contains(src)) continue;
        require(
            !owners.containsKey(src.table())
                && links.stream().noneMatch(l -> src.table().equals(l.table())),
            "该表已有映射，不能自动改绑 " + src.table());
        sources.add(src);
        owners.put(src.table(), e.name());
        change("来源", e.name(), src.table() + "." + src.column());
      }
    var names = new HashSet<String>();
    if (e.properties() != null)
      for (var field : e.properties()) {
        require(field != null && names.add(field.name()), "模型返回空属性或重复属性编码");
        MappingValidator.api(field.name());
        Property previous = props.get(field.name());
        var f = previous == null ? infer(e.name(), field, sources) : field;
        boolean mapped = f.table() != null || f.column() != null;
        String type = f.type();
        if (mapped) {
          require(
              f.column() != null && sources.stream().anyMatch(s -> s.table().equals(f.table())),
              "属性引用了未绑定的表或缺少列 " + f.name());
          String logical = table(f.table()).field(f.column()).logical();
          require(logical != null && (type == null || logical.equals(type)), "字段类型不兼容 " + f.name());
          type = logical;
          require(
              props.values().stream()
                  .noneMatch(
                      p ->
                          f.table().equals(p.table())
                              && f.column().equals(p.column())
                              && !p.name().equals(f.name())),
              "该列已经映射到其他属性 " + f.column());
        }
        if (previous != null) {
          if (!mapped
              || (f.table().equals(previous.table()) && f.column().equals(previous.column())))
            continue;
          require(
              MappingValidator.blank(previous.table())
                  && MappingValidator.blank(previous.column())
                  && type.equals(previous.type()),
              "不可覆盖已有属性映射 " + f.name());
          props.put(
              f.name(),
              new Property(
                  previous.name(),
                  previous.label(),
                  type,
                  f.table(),
                  f.column(),
                  previous.id(),
                  previous.notes()));
        } else {
          require(type != null, "逻辑属性缺少类型 " + f.name());
          props.put(f.name(), new Property(f.name(), f.label(), type, f.table(), f.column()));
        }
        change(
            previous == null ? "属性" : "属性映射",
            e.name() + "." + f.name(),
            mapped ? f.table() + "." + f.column() : type);
      }
    objects.put(
        e.name(),
        new ObjectType(
            e.name(),
            old == null ? e.label() : old.label(),
            old == null ? e.key() : old.key(),
            old == null ? e.title() : old.title(),
            sources,
            new ArrayList<>(props.values()),
            old == null ? null : old.id(),
            old == null ? null : old.notes()));
  }

  private void addLink(Edge e) {
    require(
        e != null && objects.containsKey(e.from()) && objects.containsKey(e.to()),
        "模型关系的端点必须为本领域对象");
    String method = e.method() == null ? "LOGICAL" : e.method();
    if (method.equals("JOIN_TABLE")) {
      var join = table(e.table());
      require(
          !owners.containsKey(e.table()) && e.sourceColumn() != null && e.targetColumn() != null,
          "中间表映射不完整或与对象来源冲突");
      join.field(e.sourceColumn());
      join.field(e.targetColumn());
    } else {
      require(method.equals("LOGICAL") || method.equals("FOREIGN_KEY"), "不支持的 AI 关系类型");
      require(
          e.table() == null && e.sourceColumn() == null && e.targetColumn() == null,
          "非中间表关系不能指定中间表");
    }
    require(method.equals("FOREIGN_KEY") == (e.foreignProperty() != null), "请检查关系的外键属性");
    String card =
        e.cardinality() != null
            ? e.cardinality()
            : method.equals("JOIN_TABLE") ? "MANY_TO_MANY" : "MANY_TO_ONE";
    var proposed =
        new Link(
            e.name(),
            e.inverse(),
            e.label(),
            e.from(),
            e.to(),
            method,
            card,
            e.foreignProperty(),
            e.table(),
            e.sourceColumn(),
            e.targetColumn(),
            null,
            null,
            null,
            null,
            null);
    for (var l : links)
      if (Objects.equals(l.name(), e.name())) {
        require(
            Objects.equals(l.inverse(), e.inverse())
                && e.from().equals(l.from())
                && e.to().equals(l.to())
                && method.equals(l.method())
                && card.equals(l.cardinality())
                && Objects.equals(l.foreignProperty(), e.foreignProperty())
                && Objects.equals(l.table(), e.table())
                && Objects.equals(l.sourceColumn(), e.sourceColumn())
                && Objects.equals(l.targetColumn(), e.targetColumn()),
            "关系编码已存在且映射不同 " + e.name());
        return;
      }
    links.add(proposed);
    change("关系", e.name(), e.from() + " → " + e.to() + " · " + method);
  }
}
