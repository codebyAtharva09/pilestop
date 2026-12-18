/** SigV4 presigned WebSocket URL for AWS IoT Core MQTT, with Web Crypto only. */
export type Credentials = { accessKeyId: string; secretKey: string; sessionToken: string };

const enc = new TextEncoder();
const hex = (b: ArrayBuffer) => [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, '0')).join('');
const sha256 = async (s: string) => hex(await crypto.subtle.digest('SHA-256', enc.encode(s)));

async function hmac(key: BufferSource, data: string): Promise<ArrayBuffer> {
  const k = await crypto.subtle.importKey('raw', key, { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  return crypto.subtle.sign('HMAC', k, enc.encode(data));
}

export async function presignIotUrl(endpoint: string, region: string, c: Credentials, now: Date = new Date()): Promise<string> {
  const amzDate = now.toISOString().replace(/[-:]|\.\d{3}/g, '');
  const day = amzDate.slice(0, 8);
  const scope = `${day}/${region}/iotdevicegateway/aws4_request`;
  const query =
    `X-Amz-Algorithm=AWS4-HMAC-SHA256&X-Amz-Credential=${encodeURIComponent(`${c.accessKeyId}/${scope}`)}` +
    `&X-Amz-Date=${amzDate}&X-Amz-SignedHeaders=host`;
  const canonical = ['GET', '/mqtt', query, `host:${endpoint}`, '', 'host', await sha256('')].join('\n');
  const toSign = ['AWS4-HMAC-SHA256', amzDate, scope, await sha256(canonical)].join('\n');
  let key: ArrayBuffer = await hmac(enc.encode(`AWS4${c.secretKey}`), day);
  for (const part of [region, 'iotdevicegateway', 'aws4_request']) key = await hmac(key, part);
  const signature = hex(await hmac(key, toSign));
  // IoT Core wants the session token appended after signing, not inside the signature
  return `wss://${endpoint}/mqtt?${query}&X-Amz-Signature=${signature}&X-Amz-Security-Token=${encodeURIComponent(c.sessionToken)}`;
}
