import { createMealServer } from './src/server-app.mjs';

const port = Number(process.env.PORT || 5173);
const app = createMealServer();

app.server.listen(port, '0.0.0.0', () => {
  console.log(`昊食点餐系统已启动：http://localhost:${port}`);
});

function shutdown() {
  app.server.close(() => {
    app.close();
    process.exit(0);
  });
}

process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);
