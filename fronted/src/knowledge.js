import {
  CLASS_RELATION_CATEGORIES,
  RELATIONSHIP_RELATION_CATEGORIES,
} from "./ucLayout.js";

export const categories = {
  SOURCE: "来源",
  RELATED_ASSETS: "相关资产",
  CHILD_OF: "继承自",
  EQUIVALENT_TO: "等价类",
  REPLACES: "替代",
  CHILD_RELATIONSHIP_OF: "子关系",
  EQUIVALENT_RELATIONSHIP: "等价关系",
};
const $ = (id) => document.getElementById(id);
const kindNames = {
  CLASS: "对象",
  PROPERTY: "属性",
  RELATIONSHIP: "关系",
  DEFAULT: "知识页",
};
export function knowledgeTools(ctx) {
  const {
    model,
    tables,
    domains,
    revision,
    request,
    btn,
    esc,
    dialog,
    close,
    table,
    options,
    label,
    notify,
    render,
    change,
    refresh,
    active,
  } = ctx;
  const base = "/api/domains/" + encodeURIComponent(model.domain),
    path = base + "/pages";
  const input = (id, value, hint = "") =>
    `<input id="${id}" value="${esc(value)}" placeholder="${esc(hint)}">`;
  const area = (id, value) =>
    `<textarea id="${id}" class="copy">${esc(value)}</textarea>`;
  const val = (id) => $(id).value.trim() || null;
  const markdown = (body) =>
    esc(body)
      .replace(/^#{1,4} (.+)$/gm, "<h3>$1</h3>")
      .replace(/\*\*([^*]+)\*\*/g, "<b>$1</b>")
      .replace(/^- /gm, "• ")
      .replace(/<\/h3>\n/g, "</h3>")
      .replace(/\n/g, "<br>");
  const targetLabel = (t, list) =>
    t.domain +
    " / " +
    kindNames[t.type] +
    " / " +
    (t.parent
      ? (list.find((p) => p.id === t.parent)?.name || "") + " · "
      : "") +
    t.name;
  function confirm(text, action) {
    dialog(
      "确认删除",
      "<p>" +
        esc(text) +
        "</p>" +
        btn("取消", close) +
        " " +
        btn("确认删除", action, "danger"),
    );
  }
  async function editor(item, kind, save) {
    const n = item.notes || {},
      refs = structuredClone(n.refs || []);
    const targets = await request("/api/targets");
    const allowed =
      kind === "CLASS"
        ? CLASS_RELATION_CATEGORIES
        : kind === "RELATIONSHIP"
          ? RELATIONSHIP_RELATION_CATEGORIES
          : [];
    const methods = [...allowed, "SOURCE", "RELATED_ASSETS"];
    const isPage = kind === "DEFAULT";
    if (!isPage) {
      const add = (obj, type) => {
        if (obj.id && !targets.some((t) => t.id === obj.id))
          targets.push({
            id: obj.id,
            domain: model.domain,
            type,
            name: obj.label,
          });
      };
      model.objects.forEach((o) => {
        add(o, "CLASS");
        o.properties.forEach((p) => add(p, "PROPERTY"));
      });
      model.links.forEach((l) => add(l, "RELATIONSHIP"));
    }
    function apply(publish) {
      const notes = {
        owner: val("owner"),
        description: val("desc"),
        body: val("bodyText"),
        synonyms: $("aliases")
          .value.split(/[,，]/)
          .map((x) => x.trim())
          .filter(Boolean),
        refs,
      };
      if (kind === "RELATIONSHIP") notes.axioms = val("axioms");
      return save(notes, publish, isPage ? val("pageTitle") : null);
    }
    dialog(
      isPage
        ? item.id
          ? "编辑知识页"
          : "新建知识页"
        : item.label + " · 说明与关联",
      `
     <div class="note-form">
     ${isPage ? label("知识标题", input("pageTitle", item.title)) : "<small>" + esc(item.id || item.name) + "</small>"}
     <div class="fields">${label("负责人", input("owner", n.owner))}${label("同义词", input("aliases", n.synonyms?.join(", "), "逗号分隔"))}</div>
     ${label("描述", input("desc", n.description))}
     ${label("正文 · Markdown", area("bodyText", n.body))}
     ${kind === "RELATIONSHIP" ? label("OWL / SHACL 公理 · Turtle 文本", area("axioms", n.axioms)) : ""}
     <h3>语义与资产关联</h3><div id="refList"></div>
     <div class="row"><select aria-label="关联类别" id="category">${options(methods.map((c) => [c, categories[c]]))}</select>
     <select aria-label="目标类型" id="refKind"></select><span id="pickTarget"></span>${btn("添加关联", addRef)}</div>
     <div class="row end">${isPage ? btn("保存页面草稿", () => apply(false)) + btn("发布知识页", () => apply(true), "primary") : btn("应用到编辑区", () => apply(false), "primary")}</div></div>`,
    );
    function show() {
      $("refList").innerHTML = refs
        .map((r, i) => {
          const t = targets.find((t) => t.id === r.target);
          return (
            '<div class="row"><span class="badge">' +
            categories[r.category] +
            "</span>" +
            esc(r.url || r.table || (t ? targetLabel(t, targets) : r.target)) +
            btn(
              "解除",
              () => {
                refs.splice(i, 1);
                show();
              },
              "danger",
            ) +
            "</div>"
          );
        })
        .join("");
    }
    function pick() {
      const typed = allowed.includes($("category").value);
      const candidates = targets.filter(
        (t) => t.id !== item.id && (!typed || t.type === kind),
      );
      $("pickTarget").innerHTML =
        $("refKind").value === "url"
          ? input("refTarget", "", "https://…")
          : '<select aria-label="关联目标" id="refTarget">' +
            options([
              ["", "选择目标"],
              ...($("refKind").value === "table"
                ? tables
                : candidates.map((t) => [t.id, targetLabel(t, targets)])),
            ]) +
            "</select>";
    }
    function type() {
      $("refKind").innerHTML = options([
        ["target", "本体页面"],
        ...(allowed.includes($("category").value)
          ? []
          : [
              ["table", "业务表"],
              ["url", "网址"],
            ]),
      ]);
      pick();
    }
    function addRef() {
      if (!val("refTarget")) throw Error("请选择目标");
      refs.push({
        category: val("category"),
        [val("refKind")]: val("refTarget"),
      });
      show();
      pick();
    }
    $("category").onchange = type;
    $("refKind").onchange = pick;
    type();
    show();
  }
  function editNotes(item, kind) {
    return editor(item, kind, (notes) => {
      close();
      change(() => {
        item.notes = notes;
      })();
    });
  }
  async function articles() {
    if (!revision) {
      $("work").innerHTML =
        "<article>请先保存领域，再创建独立知识页面。</article>";
      return;
    }
    const [entries, targets, online] = await Promise.all([
      request(path),
      request("/api/targets"),
      request(path + "?live=true"),
    ]);
    if (!active()) return;
    function edit(e, version = e) {
      return editor(
        version?.page || {},
        "DEFAULT",
        async (notes, publish, title) => {
          const result = await request(
            path + "?expected=" + (e?.revision || 0) + "&publish=" + publish,
            "PUT",
            { id: e?.page.id, title, notes },
          );
          close();
          await articles();
          notify(
            "知识页已" +
              (publish ? "发布" : "保存为草稿") +
              " · v" +
              result.revision,
          );
        },
      );
    }
    async function versions(e) {
      const rows = await request(path + "/" + e.page.id + "/history");
      dialog(
        "页面历史 · " + e.page.title,
        table(
          ["版本", "标题", "状态", ""],
          rows.map((v) => [
            v.revision,
            esc(v.page.title),
            v.published ? "已发布" : "草稿",
            btn("载入编辑", () => edit(e, v)),
          ]),
        ),
      );
    }
    function draw(e) {
      const p = e?.page,
        n = p?.notes;
      const refHtml = (n?.refs || [])
        .map((r) => {
          const t = targets.find((t) => t.id === r.target);
          return (
            '<div class="row ref-line"><span class="badge">' +
            categories[r.category] +
            "</span>" +
            esc(r.url || r.table || (t ? targetLabel(t, targets) : r.target)) +
            "</div>"
          );
        })
        .join("");
      const live = online.find((o) => o.page.id === p?.id);
      $("work").innerHTML =
        `<div class="split"><aside>${entries.map((x) => btn(x.page.title, () => draw(x), x === e ? "active" : "")).join("")}${btn("＋ 新建知识页", () => edit(), "add")}</aside>
     <article>${
       !p
         ? "从术语、规则或指标开始编写。知识页面独立保存和发布。"
         : `
      <div class="row"><h2>${esc(p.title)}</h2><span class="badge">${e.published ? "已发布" : "草稿"} v${e.revision}</span>
      ${!e.published && live ? "<small>在线 v" + live.revision + "</small>" : ""}
      <div class="push row">${btn("页面历史", () => versions(e))}${btn("编辑知识页", () => edit(e), "primary")}${btn(
        "删除",
        () =>
          confirm("删除本页及全部历史版本？", async () => {
            await request(
              path + "/" + p.id + "?expected=" + e.revision,
              "DELETE",
            );
            close();
            await articles();
          }),
        "danger",
      )}</div></div>
      <p>${esc(n.description)}</p><div class="row"><small>负责人 · ${esc(n.owner || "未指定")}</small>
      ${n.synonyms.map((a) => '<span class="pill">' + esc(a) + "</span>").join("")}</div>
      <div class="prose">${markdown(n.body || "暂无正文")}</div>
      <h3>来源与关联</h3>${refHtml || "<p>暂无关联</p>"}<small class="identity">ID　${esc(p.id)}</small>`
     }</article></div>`;
    }
    draw(entries.find((e) => e.page.id === ctx.selected) || entries[0]);
  }
  function settings() {
    $("work").innerHTML =
      `<article><div class="row"><h2>领域设置</h2><span class="badge">${esc(model.domain)}</span></div><p>标签键将具有相同标签的业务表和 Schema 纳入此领域。保存到编辑区后，随模型一起发布。</p>
   <div class="fields">${label("副标题", input("subtitle", model.subtitle))}${label("标签键", input("domainTag", model.tagKey || model.domain))}</div>
   <div class="fields">${label("图标名", input("iconName", model.iconName, "例如 book"))}${label("图标颜色", input("iconColor", model.iconColor, "#067969"))}</div>
   ${label("领域描述", area("domainDesc", model.description))}
   <div class="row">${btn(
     "应用设置",
     change(() =>
       Object.assign(model, {
         subtitle: val("subtitle"),
         tagKey: val("domainTag") || model.domain,
         description: val("domainDesc"),
         iconName: val("iconName"),
         iconColor: val("iconColor"),
       }),
     ),
     "primary",
   )}
   ${
     revision
       ? btn(
           "删除领域",
           () =>
             confirm(
               "删除 " +
                 model.domain +
                 " 的模型和所有历史？独立知识页和外部引用会阻止删除。",
               async () => {
                 await request(
                   base + "?expected=" + revision + "&force=true",
                   "DELETE",
                 );
                 location.reload();
               },
             ),
           "danger",
         )
       : ""
   }</div></article>
   <article><h2>全部领域</h2>${table(
     ["标识", "副标题", "标签键", "状态", "当前版本"],
     domains.map((d) => [
       esc(d.domain),
       esc(d.subtitle),
       esc(d.tag_key),
       d.live ? "在线 v" + d.live : "草稿",
       d.revision,
     ]),
   )}</article>`;
  }
  async function assets() {
    const assets = await request("/api/assets");
    if (!active()) return;
    function draw(a) {
      $("work").innerHTML =
        `<div class="split"><aside>${assets.map((x) => btn(x.table, () => draw(x), x === a ? "active" : "")).join("")}</aside>
      <div><article><div class="row"><h2>源表目录</h2>${btn("重新读取", refresh)}</div>
      ${
        a
          ? `<p><code>${esc(a.table)}</code>　所属领域　${a.domains.map((d) => '<span class="badge">' + esc(d) + "</span>").join(" ") || "未归属"}</p>
      ${table(
        ["字段", "PG 类型", "非空唯一键", "注释"],
        a.fields.map((x) => [
          esc(x.column),
          esc(x.type),
          x.key ? "是" : "",
          esc(x.comment),
        ]),
      )}</article>
      <article><h2>资产标签</h2><p>仅保存在配置库中。Schema 的标签自动覆盖该 Schema 下所有表。</p>
      <div class="row"><select id="assetName">${options([
        [a.table, "表 · " + a.table],
        [a.table.split(".")[0], "Schema · " + a.table.split(".")[0]],
      ])}</select>
      ${input("tagKey", model.tagKey || model.domain, "标签键")}${input("tagValue", "", "标签值，可空")}
      ${btn(
        "设置标签",
        async () => {
          await request("/api/tags", "PUT", {
            asset: val("assetName"),
            key: val("tagKey"),
            value: val("tagValue") || "",
          });
          await reload(a);
        },
        "primary",
      )}</div>
      ${table(
        ["标签来源", "键", "值", ""],
        a.tags.map((t) => [
          esc(t.asset),
          esc(t.key),
          esc(t.value),
          btn(
            "移除",
            () =>
              confirm(
                "解除该资产标签？Schema 标签会影响其下所有表。",
                async () => {
                  await request(
                    "/api/tags?" +
                      new URLSearchParams({ asset: t.asset, key: t.key }),
                    "DELETE",
                  );
                  close();
                  await reload(a);
                },
              ),
            "danger",
          ),
        ]),
      )}`
          : "<p>未发现业务表。配置 OC_SOURCE_URL 和只读用户后重新启动服务。</p>"
      }</article></div></div>`;
    }
    async function reload(a) {
      const data = await request("/api/assets");
      if (active()) {
        assets.splice(0, assets.length, ...data);
        draw(assets.find((x) => x.table === a.table) || assets[0]);
      }
    }
    draw(assets[ctx.selected] || assets[0]);
  }
  return { articles, editNotes, settings, assets };
}
