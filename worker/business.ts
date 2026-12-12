export function createWorker(_config: unknown) {
  return {fetch: async (_req: Request) => new Response('', {status: 501})};
}
