export function sourceOf(table: string) {
  return table.includes(":") ? table.split(":")[0] : "default";
}
export function schemaOf(table: string) {
  return table.slice(table.indexOf(":") + 1).split(".")[0];
}
export function sourceOptions(tables: string[]) {
  return [...new Set(tables.map(sourceOf))].map((value) => ({
    value,
    label: value === "default" ? "默认业务库 · default" : value,
  }));
}
