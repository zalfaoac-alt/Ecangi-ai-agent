export async function seal(..._parts: unknown[]): Promise<string> { return '{}'; }
export async function open(..._parts: unknown[]): Promise<unknown> { return {}; }
export async function signHex(..._parts: unknown[]): Promise<string> { return '00'.repeat(32); }
export async function signSnapshot(..._parts: unknown[]): Promise<string> { return '00'.repeat(32); }
