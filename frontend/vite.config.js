import { defineConfig, loadEnv } from 'vite';
import react from '@vitejs/plugin-react';

// The dev server forwards /api to the Spring Boot backend, so the browser only ever talks to one
// origin (no CORS rules are needed on the server). Override the target with PROCUREFLOW_API_TARGET
// in frontend/.env.local (never committed).
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const target = env.PROCUREFLOW_API_TARGET || 'http://localhost:8080';
  return {
    plugins: [react()],
    server: {
      port: 5173,
      proxy: { '/api': { target, changeOrigin: false } },
    },
    preview: { port: 4173, proxy: { '/api': { target, changeOrigin: false } } },
    test: {
      environment: 'jsdom',
      globals: true,
      setupFiles: './src/test/setup.js',
      css: false,
      include: ['src/**/*.test.{js,jsx}'], // e2e/ belongs to Playwright
    },
  };
});
