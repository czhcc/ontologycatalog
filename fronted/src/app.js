import { buildDomainGraph, neighborhood } from "./domainGraph.js";
("use strict");
const $ = (id) => document.getElementById(id);
const esc = (s) =>
  String(s ?? "").replace(
    /[&<>"']/g,
    (c) =>
      ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[
        c
      ],
  );
const enc = encodeURIComponent;
let fields = [],
  tables = [],
  domains = [],
  model = null,
  revision = 0,
  tab = 0,
  selected = 0,
  dirty = false;
let events = [],
  searchId = 0;

async function request(path, method = "GET", data) {
  const r = await fetch(path, {
    method,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(data),
  });
  const result = JSON.parse(await r.text(), (key, value, context) =>
    typeof value === "number" &&
    Number.isInteger(value) &&
    !Number.isSafeInteger(value) &&
    context?.source
      ? context.source
      : value,
  );
  if (!r.ok) throw Error(result.message || "请求失败 " + r.status);
  return result;
}
function notify(message = "", error = false) {
  $("notice").className = error ? "err" : "";
  $("notice").textContent = message;
}
async function run(action) {
  try {
    await action();
  } catch (e) {
    notify(e.message, true);
  }
}
function event(fn) {
  return events.push(fn) - 1;
}
document.addEventListener("click", (e) => {
  const btn = e.target.closest("button[data-i]");
  if (btn) run(events[btn.dataset.i]);
});
document.addEventListener("change", (e) => {
  if (e.target.dataset.change !== undefined)
    run(() => events[e.target.dataset.change](e.target.value));
});
document.addEventListener("input", (e) => {
  if (e.target.dataset.text !== undefined)
    events[e.target.dataset.text](e.target.value);
});
function btn(text, fn, css = "") {
  return `<button type="button" class="${css}" data-i="${event(fn)}">${esc(text)}</button>`;
}
function options(choices, val) {
  return choices
    .map((x) => {
      const [v, label] = Array.isArray(x) ? x : [x, x];
      return `<option value="${esc(v)}" ${val === v ? "selected" : ""}>${esc(label)}</option>`;
    })
    .join("");
}
function select(choices, val, fn) {
  return `<select data-change="${event(fn)}">${options([["", "请选择"], ...choices], val)}</select>`;
}
function edit(o, k, choices, after = () => {}) {
  const set = (v) => {
    const obj = tab === 0 ? model.objects[selected] : null;
    if (
      obj &&
      obj.title === o[k] &&
      ((o === obj && k === "key") ||
        (k === "name" && obj.properties.includes(o)))
    )
      obj.title = v;
    o[k] = v;
    if (!choices && obj && (k === "name" || k === "key")) {
      const title = document.querySelector(
        "#work article:first-child .fields select",
      );
      if (title)
        title.innerHTML = options(
          [
            ["", "请选择"],
            obj.key,
            ...obj.properties.map((p) => p.name),
          ].filter(Boolean),
          obj.title,
        );
    }
    if (k === "label" && (o === obj || o === model.links[selected])) {
      const active = document.querySelector("aside .active");
      if (active) active.textContent = v || "未命名";
    }
    after(v);
    dirty = true;
    if (choices) render();
    else $("status").textContent = "未保存 · 编辑 v" + revision;
  };
  if (choices) return select(choices, o[k], set);
  return `<input value="${esc(o[k])}" data-text="${event(set)}">`;
}
function label(text, control) {
  return `<label>${esc(text)}${control}</label>`;
}
function table(head, rows) {
  return `<div class="scroll"><table><thead><tr>${head.map((x) => "<th>" + esc(x) + "</th>").join("")}</tr></thead>
    <tbody>${rows.map((row) => "<tr>" + row.map((c) => "<td>" + c + "</td>").join("") + "</tr>").join("")}</tbody></table></div>`;
}
function change(fn) {
  return () => {
    fn();
    dirty = true;
    render();
  };
}
function remove(list, i) {
  return btn(
    "移除",
    change(() => list.splice(i, 1)),
    "danger",
  );
}
function dialog(title, body) {
  $("content").innerHTML = "<h2>" + esc(title) + "</h2>" + body;
  $("modal").showModal();
}
function close() {
  $("modal").close();
}
function guard(fn) {
  if (!dirty) return fn();
  dialog(
    "放弃尚未保存的更改？",
    "<p>可先取消并保存草稿。</p>" +
      btn("取消", close) +
      " " +
      btn(
        "放弃更改",
        () => {
          close();
          dirty = false;
          return fn();
        },
        "danger",
      ),
  );
}
async function refresh() {
  domains = await request("/api/domains");
  $("domains").innerHTML = options(
    [["", "选择领域"], ...domains.map((x) => x.domain)],
    model?.domain,
  );
}
async function load(domain) {
  const s = await request("/api/domains/" + enc(domain));
  model = s.model;
  revision = s.revision;
  selected = tab = 0;
  dirty = false;
  notify();
  render();
}
async function save(publish) {
  const path =
    "/api/domains/" +
    enc(model.domain) +
    "?expected=" +
    revision +
    "&publish=" +
    publish;
  const saved = JSON.stringify(model);
  const before = model;
  const s = await request(path, "PUT", model);
  if (before !== model) {
    await refresh();
    return;
  }
  revision = s.revision;
  dirty = saved !== JSON.stringify(model);
  await refresh();
  render();
  notify(
    publish
      ? "已发布版本 " + revision + "，对象浏览使用此版本。"
      : "草稿已保存，线上版本保持不变。",
  );
}
function start(example) {
  return guard(async () => {
    const m = example
      ? await request("/example.json")
      : { domain: "", description: "", objects: [], links: [] };
    dialog(
      example ? "载入人员示例" : "新建业务领域",
      '<p>使用小写字母、数字、短横线或下划线。领域标识创建后保持不变。</p><input id="newId" placeholder="例如 hr" value="' +
        m.domain +
        '"><p></p>' +
        btn(
          "开始建模",
          () => {
            const name = $("newId").value.trim();
            if (
              !/^[a-z][a-z0-9_-]{0,62}$/.test(name) ||
              domains.some((x) => x.domain === name)
            ) {
              $("newId").setCustomValidity("标识不合法或领域已存在");
              $("newId").reportValidity();
              return;
            }
            close();
            model = m;
            model.domain = name;
            selected = tab = revision = 0;
            dirty = true;
            notify();
            render();
          },
          "primary",
        ),
    );
  });
}
function jsonEditor() {
  dialog(
    "模型 JSON",
    '<p>可复制配置或粘贴新模型。领域标识须与当前领域一致。</p><textarea id="raw" spellcheck="false"></textarea><p id="parseError"></p>' +
      btn(
        "应用到编辑区",
        async () => {
          try {
            const candidate = JSON.parse($("raw").value);
            if (candidate.domain !== model.domain)
              throw Error("领域标识不一致");
            await request("/api/validate", "POST", candidate);
            close();
            model = candidate;
            dirty = true;
            selected = tab = 0;
            render();
          } catch (e) {
            $("parseError").textContent = e.message;
          }
        },
        "primary",
      ),
  );
  $("raw").value = JSON.stringify(model, null, 2);
}
async function history() {
  const rows = await request("/api/domains/" + enc(model.domain) + "/history");
  dialog(
    "版本记录",
    "<p>载入旧版本只会替换当前编辑内容。重新发布后生效。</p>" +
      table(
        ["版本", "状态", "保存时间", ""],
        rows.map((r) => [
          r.revision,
          r.published ? "已发布" : "草稿",
          esc(new Date(r.created_at).toLocaleString()),
          btn("载入", async () => {
            const s = await request(
              "/api/domains/" + enc(model.domain) + "?revision=" + r.revision,
            );
            close();
            model = s.model;
            dirty = true;
            tab = selected = 0;
            render();
            notify("已载入历史版本 " + s.revision);
          }),
        ]),
      ),
  );
}
function render() {
  events = [];
  searchId++;
  $("domains").value = domains.some((x) => x.domain === model?.domain)
    ? model.domain
    : "";
  if (!model) {
    $("work").innerHTML =
      '<article class="hero"><span class="badge">PostgreSQL · 实时映射</span><h2>从一张业务表开始建模</h2><p>选择可读的数据表，指定对象主键，再将不同来源的属性组合成对象。发布后可以查看实例，并沿关系双向查询。</p>' +
      btn("新建领域", () => start(false), "primary") +
      " " +
      btn("载入人员示例", () => start(true)) +
      "</article>";
    return;
  }
  $("title").textContent = model.domain;
  const live = domains.find((x) => x.domain === model.domain)?.live;
  $("status").textContent =
    (dirty ? "未保存 · " : "") +
    "编辑 v" +
    revision +
    " / " +
    (live ? "在线 v" + live : "尚未发布");
  $("actions").innerHTML =
    btn("版本记录", history) +
    btn("模型 JSON", jsonEditor) +
    btn("检查映射", async () => {
      await request("/api/validate", "POST", model);
      notify("检查通过，字段、主键及关系映射均有效。");
    }) +
    btn("保存草稿", () => save(false)) +
    btn("发布", () => save(true), "primary");
  $("tabs").innerHTML = [
    "对象类型 · " + model.objects.length,
    "关系类型 · " + model.links.length,
    "对象浏览",
    "源表目录",
    "本体检索",
    "领域关系图",
  ]
    .map((x, i) =>
      btn(
        x,
        () => {
          selected = 0;
          tab = i;
          notify();
          render();
        },
        i === tab ? "active" : "",
      ),
    )
    .join("");
  if (tab === 5) {
    $("work").innerHTML = "<article>正在加载已发布的本体…</article>";
    run(() => showGraph(searchId, live));
    return;
  }
  if (tab === 2) {
    $("work").innerHTML = "<article>正在加载已发布模型…</article>";
    run(() => browse(searchId));
    return;
  }
  if (tab === 4) {
    $("work").innerHTML =
      '<article><h2>本体检索</h2><p>在已发布的对象、属性和关系中查找名称、API 名、表名或列名。</p><div class="row"><input id="query" style="max-width:320px" placeholder="例如 full_name">' +
      btn(
        "搜索",
        async () => {
          const out = $("hits");
          const result = await request(
            "/api/domains/" +
              enc(model.domain) +
              "/search?q=" +
              enc($("query").value),
          );
          out.innerHTML = result.length
            ? table(
                ["类型", "名称", "映射列", "页面 ID"],
                result.map((h) => [
                  esc(h.type),
                  esc(h.name),
                  esc(h.propertyColumn),
                  esc(h.id),
                ]),
              )
            : "<p>未找到匹配项</p>";
        },
        "primary",
      ) +
      '</div><div id="hits"></div></article>';
    return;
  }
  if (tab === 3) {
    $("work").innerHTML =
      '<article><div class="row"><h2>源表目录</h2>' +
      btn("重新读取", async () => {
        await discover();
        render();
      }) +
      "</div>" +
      table(
        ["表名", "字段", "PG 类型", "非空唯一键", "注释"],
        fields.map((f) => [
          esc(f.table),
          esc(f.column),
          esc(f.type),
          f.key ? "是" : "",
          esc(f.comment),
        ]),
      ) +
      "</article>";
    return;
  }
  const list = tab ? model.links : model.objects;
  selected = Math.max(0, Math.min(selected, list.length - 1));
  $("work").innerHTML =
    '<div class="split"><aside>' +
    list
      .map((item, i) =>
        btn(
          item.label || item.name || "未命名",
          () => {
            selected = i;
            render();
          },
          selected === i ? "active" : "",
        ),
      )
      .join("") +
    btn(
      tab ? "＋ 新增关系" : "＋ 新增对象",
      change(() => {
        selected = list.length;
        list.push(
          tab
            ? {
                name: "",
                label: "",
                inverse: "",
                method: "FOREIGN_KEY",
                cardinality: "MANY_TO_ONE",
              }
            : {
                name: "",
                label: "",
                key: "id",
                title: "id",
                sources: [],
                properties: [],
              },
        );
      }),
      "add",
    ) +
    "</aside><div>" +
    (list.length
      ? tab
        ? linkEditor(list[selected])
        : objectEditor(list[selected])
      : "<article>请先添加" + (tab ? "关系" : "对象类型") + "</article>") +
    "</div></div>";
}
function columns(t, key = false) {
  return fields
    .filter((f) => f.table === t && (!key || f.key))
    .map((f) => [f.column, f.column + " · " + f.type]);
}
function objectEditor(o) {
  const propNames = [o.key, ...o.properties.map((p) => p.name)].filter(Boolean);
  return `<article><div class="row"><h2>对象定义</h2><div class="push">${remove(model.objects, selected)}</div></div>
    <div class="fields">${label("显示名称", edit(o, "label"))}${label("API 名", edit(o, "name"))}
    ${label("主键属性", edit(o, "key"))}${label("标题属性", edit(o, "title", propNames))}</div></article>
    <article><div class="row"><h2>数据源</h2><div class="push">${btn(
      "＋ 绑定表",
      change(() => o.sources.push({})),
    )}</div></div>
    <p>选择各表中表示同一对象的非空唯一列。未匹配到的属性保留为空。</p>
    ${table(
      ["业务表", "对应主键", ""],
      o.sources.map((s, i) => [
        edit(s, "table", tables, () => (s.column = "")),
        edit(s, "column", columns(s.table, true)),
        remove(o.sources, i),
      ]),
    )}</article>
    <article><div class="row"><h2>属性映射</h2><div class="push">${btn(
      "＋ 添加属性",
      change(() =>
        o.properties.push({ type: "STRING", table: o.sources[0]?.table }),
      ),
    )}</div></div>
    ${table(
      ["显示名称", "API 名", "来源表", "列名", "属性类型", ""],
      o.properties.map((p, i) => [
        edit(p, "label"),
        edit(p, "name"),
        edit(
          p,
          "table",
          o.sources.map((s) => s.table).filter(Boolean),
          () => (p.column = ""),
        ),
        edit(p, "column", columns(p.table), (v) => {
          const type = fields.find(
            (f) => f.table === p.table && f.column === v,
          )?.type;
          p.type =
            {
              int2: "INT",
              int4: "INT",
              int8: "INT",
              numeric: "DECIMAL",
              bool: "BOOLEAN",
              date: "DATE",
              timestamp: "DATETIME",
              timestamptz: "DATETIME",
              float4: "FLOAT",
              float8: "FLOAT",
            }[type] || "STRING";
        }),
        edit(p, "type", [
          "STRING",
          "INT",
          "BOOLEAN",
          "DATE",
          "DATETIME",
          "DECIMAL",
          "FLOAT",
        ]),
        remove(o.properties, i),
      ]),
    )}</article>`;
}
function linkEditor(l) {
  const types = model.objects.map((o) => o.name).filter(Boolean);
  const endpoint = (to) =>
    model.links
      .filter(
        (x) =>
          x.method === "FOREIGN_KEY" && x.from === l.backing && x.to === to,
      )
      .map((x) => x.name);
  const method = edit(
    l,
    "method",
    [
      ["FOREIGN_KEY", "对象外键"],
      ["JOIN_TABLE", "中间表"],
      ["OBJECT_BACKED", "关系对象"],
    ],
    (v) => {
      for (const k of [
        "foreignProperty",
        "table",
        "sourceColumn",
        "targetColumn",
        "backing",
        "sourceLink",
        "targetLink",
      ])
        delete l[k];
      l.cardinality = v === "FOREIGN_KEY" ? "MANY_TO_ONE" : "MANY_TO_MANY";
    },
  );
  let extra = "";
  if (l.method === "FOREIGN_KEY") {
    const fields =
      model.objects
        .find((x) => x.name === l.from)
        ?.properties.map((p) => p.name) || [];
    extra =
      label("源对象外键属性", edit(l, "foreignProperty", fields)) +
      label("基数", edit(l, "cardinality", ["MANY_TO_ONE", "ONE_TO_ONE"]));
  } else if (l.method === "JOIN_TABLE") {
    extra =
      label(
        "中间表",
        edit(l, "table", tables, () => (l.sourceColumn = l.targetColumn = "")),
      ) +
      label("指向源对象的列", edit(l, "sourceColumn", columns(l.table))) +
      label("指向目标对象的列", edit(l, "targetColumn", columns(l.table)));
  } else {
    extra =
      label(
        "关系对象",
        edit(l, "backing", types, () => (l.sourceLink = l.targetLink = "")),
      ) +
      label("到源端的外键关系", edit(l, "sourceLink", endpoint(l.from))) +
      label("到目标端的外键关系", edit(l, "targetLink", endpoint(l.to)));
  }
  return `<article><div class="row"><h2>关系定义</h2><div class="push">${remove(model.links, selected)}</div></div>
    <div class="fields">${label("显示名称", edit(l, "label"))}${label("正向 API", edit(l, "name"))}${label("反向 API", edit(l, "inverse"))}</div>
    <div class="fields">${label("源对象", edit(l, "from", types))}${label("目标对象", edit(l, "to", types))}</div></article>
    <article><h2>映射规则</h2><p>外键指向目标主键。中间表记录主键对，关系对象还可保存每段关系的业务属性。</p>
    <div class="fields">${label("映射方式", method)}${extra}</div></article>`;
}
async function browse(token) {
  const base = "/api/domains/" + enc(model.domain);
  if (!domains.find((d) => d.domain === model.domain)?.live) {
    $("work").innerHTML = "<article>请先发布模型，再浏览业务数据。</article>";
    return;
  }
  const live = await request(base + "?live=true");
  if (token !== searchId) return;
  const objects = live.model.objects;
  let type = objects[0],
    offset = 0,
    filter = "",
    value = "",
    direction = "",
    sourceId = "",
    serial = 0;
  async function query() {
    const seq = ++serial;
    const params = new URLSearchParams({ limit: 25, offset });
    let url = base + "/objects/" + enc(type.name);
    if (direction) {
      url += "/links/" + enc(direction);
      params.set("id", sourceId);
    } else if (filter) {
      params.set("property", filter);
      params.set("value", value);
    }
    const result = await request(url + "?" + params);
    if (token !== searchId || seq !== serial) return;
    const target = objects.find((o) => o.name === result.type);
    if (live.revision !== result.revision)
      throw Error("已发布版本发生变化，请重新进入对象浏览。");
    const directions = live.model.links.flatMap((l) => [
      ...(l.from === target.name ? [l.name] : []),
      ...(l.to === target.name ? [l.inverse] : []),
    ]);
    const rows = result.rows;
    const keys = [target.key, ...target.properties.map((p) => p.name)];
    const link = live.model.links.find(
      (l) => l.name === direction || l.inverse === direction,
    );
    const edgeType =
      link?.method === "OBJECT_BACKED" &&
      objects.find((o) => o.name === link.backing);
    const edgeFields = edgeType
      ? [
          { name: edgeType.key, label: edgeType.label + "编号" },
          ...edgeType.properties,
        ]
      : [];
    const cell = (value) => (value == null ? "<small>空</small>" : esc(value));

    const go = () => {
      offset = 0;
      return query();
    };
    const pick = (o) => {
      type = o;
      direction = filter = value = "";
      return go();
    };
    $("work").innerHTML =
      '<article><div class="row">' +
      objects
        .map((o) => btn(o.label, () => pick(o), o === target ? "primary" : ""))
        .join("") +
      "</div><p></p>" +
      (direction
        ? "<h3>" +
          esc(
            type.label +
              " / " +
              sourceId +
              " → " +
              direction +
              " → " +
              target.label,
          ) +
          "</h3>"
        : '<div class="row">' +
          select(
            [type.key, ...type.properties.map((p) => p.name)],
            filter,
            (v) => {
              filter = v;
            },
          ) +
          '<input style="width:220px" id="filterValue" placeholder="精确匹配值" value="' +
          esc(value) +
          '">' +
          btn("查询", () => {
            value = $("filterValue").value;
            return go();
          }) +
          "</div>") +
      table(
        [...keys, ...edgeFields.map((p) => p.label), "关联对象"],
        rows.map((r) => [
          ...keys.map((k) => cell(r[k])),
          ...edgeFields.map((p) => cell(r.$edge?.[p.name])),
          '<div class="link-actions">' +
            directions
              .map((n) =>
                btn(n, () => {
                  direction = n;
                  sourceId = r[target.key];
                  type = target;
                  return go();
                }),
              )
              .join(" ") +
            "</div>",
        ]),
      ) +
      '<p></p><div class="row">' +
      (offset
        ? btn("上一页", () => {
            offset -= 25;
            return query();
          })
        : "") +
      " 第 " +
      (offset / 25 + 1) +
      " 页 · " +
      rows.length +
      " 条 " +
      (rows.length === 25
        ? btn("下一页", () => {
            offset += 25;
            return query();
          })
        : "") +
      "</div></article>";
  }
  await query();
}
async function discover() {
  fields = await request("/api/tables");
  tables = [...new Set(fields.map((f) => f.table))];
  $("connection").textContent =
    "●  PostgreSQL   /   " + tables.length + " 张表";
}
$("domains").onchange = (e) => {
  const d = e.target.value;
  e.target.value = model?.domain || "";
  if (d) run(() => guard(() => load(d)));
};
$("create").onclick = () => run(() => start(false));
window.onbeforeunload = (e) => {
  if (dirty) {
    e.preventDefault();
    e.returnValue = true;
  }
};
run(async () => {
  await refresh();
  if (domains.length) await load(domains[0].domain);
  else render();
  await discover();
  render();
});

async function showGraph(token, live) {
  if (!live) {
    $("work").innerHTML =
      "<article>发布模型后即可查看领域关系图和导出本体。</article>";
    return;
  }
  const path = "/api/domains/" + enc(model.domain);
  const snapshot = await request(path + "?live=true");
  if (token !== searchId) return;
  const graph = buildDomainGraph(snapshot.model);
  const objects = graph.nodes.filter((n) => n.type === "class");
  const tableCount = graph.nodes.filter((n) => n.type === "table").length;
  const cardinalities = {
    MANY_TO_ONE: "N : 1",
    ONE_TO_ONE: "1 : 1",
    MANY_TO_MANY: "N : M",
  };
  const methods = {
    FOREIGN_KEY: "外键",
    JOIN_TABLE: "中间表",
    OBJECT_BACKED: "关系对象",
  };
  const line = (label, name, field) =>
    `<div class="prop"><span>${esc(label)}<small>${esc(name)}</small></span><code>${esc(field)}</code></div>`;
  const baseEvents = events.length;
  function draw(focus) {
    events.length = baseEvents;
    const { neighbors, properties, sources } = neighborhood(graph, focus);
    const o = focus.data;
    const keyRows = sources
      .map((s) => line("主键", o.key, s.table + "." + s.column))
      .join("");
    const propRows = properties
      .map((p) => line(p.label, p.name, p.table + "." + p.column))
      .join("");
    const branch = ({ peer, link, reverse }) => {
      const api = reverse ? link.inverse : link.name;
      const rule =
        link.method === "FOREIGN_KEY"
          ? link.from + "." + link.foreignProperty
          : link.method === "JOIN_TABLE"
            ? link.table
            : link.backing;
      const card =
        reverse && link.cardinality === "MANY_TO_ONE"
          ? "1 : N"
          : cardinalities[link.cardinality];
      return `<div class="route ${reverse ? "reverse" : ""}">
        <div class="rail"><span class="edge"><b>${esc(link.label)} <em>${card}</em></b>
        <code>${esc(api)}</code><small>${methods[link.method]} · ${esc(rule)}</small></span></div>
        <button type="button" class="peer" data-i="${event(() => draw(peer))}">
          <b>${esc(peer.name)}</b> <code>${esc(peer.ref)}</code>
          <small>${peer.data.sources.map((s) => esc(s.table)).join(" · ")}</small>
        </button></div>`;
    };
    $("work").innerHTML = `<article class="graph">
      <div class="row"><h2>领域关系图</h2><span class="badge">已发布 v${snapshot.revision}</span>
      <small>${objects.length} 个对象类型　${snapshot.model.links.length} 种关系　${tableCount} 张业务表</small>
      <a class="push" href="${path}/export.ttl" download>↓ 导出本体 (.ttl)</a></div>
      <div class="row graph-menu">${objects.map((n) => btn(n.name, () => draw(n), n === focus ? "primary" : "")).join("")}</div>
      <div class="canvas"><div class="focus"><div class="focus-title"><b>${esc(o.label)}</b>　${esc(o.name)}</div>
        ${keyRows}${propRows}</div>
        <div class="routes">${neighbors.map(branch).join("") || "<p>此对象暂无关联。</p>"}</div>
      </div>
      <small class="hint">箭头表示关系定义的方向，API 名从当前对象出发。点击右侧对象可继续探索。</small>
    </article>`;
  }
  draw(objects[0]);
}
