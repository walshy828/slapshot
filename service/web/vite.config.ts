import { defineConfig } from "vite";
import preact from "@preact/preset-vite";

// In development the API runs separately (Docker on port 8011, or SLAPSHOT_API); the built app is served by it.
const api = process.env.SLAPSHOT_API ?? "http://localhost:8011";

export default defineConfig({
  plugins: [preact()],
  server: {
    port: 5178,
    proxy: Object.fromEntries(["/api", "/net", "/jobs", "/health"].map((p) => [p, { target: api, changeOrigin: true }])),
  },
  build: { outDir: "dist", sourcemap: false },
});
