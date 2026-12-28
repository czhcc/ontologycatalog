import vue from "@vitejs/plugin-vue";
import { defineConfig, loadEnv } from "vite";

export default defineConfig(({ mode }) => {
  const { OC_API_TARGET = "http://127.0.0.1:8080" } = loadEnv(
    mode,
    import.meta.dirname,
    "OC_API_TARGET",
  );
  const server = {
    host: "127.0.0.1",
    strictPort: true,
    proxy: {
      "^/api/": { target: OC_API_TARGET, changeOrigin: true },
    },
  };

  return {
    plugins: [vue()],
    root: "src",
    envDir: "..",
    server: { ...server, port: 5173 },
    preview: { ...server, port: 4173 },
    build: {
      outDir: "../dist",
      emptyOutDir: true,
      assetsInlineLimit: 0,
    },
  };
});
