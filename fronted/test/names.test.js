import { test } from "node:test";
import assert from "node:assert/strict";
import {
  caption,
  directionName,
  displayDomain,
  domainError,
  entryOption,
  targetLabel,
} from "../src/model.ts";
import { buildDomainGraph, endpointName } from "../src/domainGraph.ts";

test("Chinese domain names and unique API codes are validated independently", () => {
  const existing = [{ domain: "hr", subtitle: "人力资源" }];
  assert.equal(domainError("人力资源", "hr_2-east", existing), "");
  assert.match(domainError("  ", "hr", []), /名称/);
  assert.match(domainError("甲".repeat(281), "hr", []), /名称/);
  assert.match(domainError("薪酬", "hr", existing), /已存在/);
  for (const code of ["", "员工", "HR", "9hr", "a/b", "a".repeat(64)])
    assert.match(domainError("员工", code, []), /编码/);
  assert.equal(domainError("甲".repeat(280), "a".repeat(63), []), "");
  assert.equal(displayDomain(existing[0]), "人力资源");
  assert.equal(displayDomain({ domain: "legacy" }), "legacy");
  assert.equal(caption("员工", "staff"), "员工 · staff");
  assert.equal(caption("hr", "hr"), "hr");
});

test("renaming labels leaves selector values, graph identifiers and endpoints unchanged", () => {
  const person = { name: "Person", label: "人员", properties: [], sources: [] };
  const link = {
    name: "reportsTo",
    inverse: "reports",
    label: "汇报给",
    from: "Person",
    to: "@dept",
  };
  const model = {
    domain: "hr",
    subtitle: "人事",
    objects: [person],
    links: [link],
  };
  const other = {
    id: "dept",
    domain: "org",
    domainName: "组织管理",
    type: "CLASS",
    name: "部门",
  };
  const before = buildDomainGraph(model, [], [other]);
  person.label = "员工";
  model.subtitle = "员工中心";
  const after = buildDomainGraph(model, [], [other]);
  assert.equal(after.nodes[0].name, "员工中心");
  assert.deepEqual(
    before.nodes.map((n) => n.id),
    after.nodes.map((n) => n.id),
  );
  assert.equal(endpointName(after, "Person"), "员工");
  assert.equal(endpointName(after, "@dept"), "组织管理 / 部门");
  assert.equal(targetLabel(other, []), "组织管理 / 对象 / 部门");
  assert.deepEqual(entryOption(person), {
    value: "Person",
    label: "员工 · Person",
  });
  assert.equal(directionName(link), "汇报给");
  assert.equal(directionName(link, true), "汇报给（反向）");
});
