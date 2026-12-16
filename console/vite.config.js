import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";
export default defineConfig({
  base: "/apps/askdata/",
  plugins: [vue()],
  build: {
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (id.includes("/zrender/")) return "renderer";
          if (id.includes("/echarts/")) return "charts";
        },
      },
    },
  },
});
