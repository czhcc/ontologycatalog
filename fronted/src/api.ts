export async function request<T = void>(
  path: string,
  method = "GET",
  data?: unknown,
): Promise<T> {
  const response = await fetch(path, {
    method,
    headers: { "X-OC-Request": "1", "Content-Type": "application/json" },
    body: JSON.stringify(data),
  });
  const text = await response.text();
  let result;
  try {
    result = text
      ? JSON.parse(text, (_key, value, context?: { source?: string }) =>
          typeof value === "number" &&
          Number.isInteger(value) &&
          !Number.isSafeInteger(value) &&
          context?.source
            ? context.source
            : value,
        )
      : undefined;
  } catch {
    throw Error(
      "无法读取服务响应，请检查后端连接（HTTP " + response.status + "）",
    );
  }
  if (response.status === 401 && path !== "/api/session")
    window.location.reload();
  if (!response.ok)
    throw Error(result?.message || "请求失败 " + response.status);
  return result;
}
