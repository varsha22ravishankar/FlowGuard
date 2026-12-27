# FlowGuard Frontend

React + TypeScript + Vite + Tailwind CSS operations console for FlowGuard.

## Prerequisites

- **Node.js 20+** and **npm 10+**

## Local Development

```bash
cd frontend
cp .env.example .env.local   # optional local overrides
npm install
npm run dev                  # starts on http://localhost:5173
```

The Vite dev server proxies `/api` and `/actuator` requests to `http://localhost:8080` (configurable via `VITE_PROXY_TARGET`).

## Verification Commands

```bash
npm run typecheck            # TypeScript strict check
npm run build                # Typecheck + production Vite bundle
npm run preview              # Preview production bundle on http://localhost:4173
```
