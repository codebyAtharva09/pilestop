import mqtt from 'mqtt';
import { presignIotUrl, type Credentials } from './sigv4';

export type Config = { region: string; iotEndpoint: string; identityPoolId: string };

export async function loadConfig(): Promise<Config | null> {
  try {
    const r = await fetch('./config.json', { cache: 'no-store' });
    if (!r.ok) return null;
    const c = (await r.json()) as Partial<Config>;
    return c.region && c.iotEndpoint && c.identityPoolId ? (c as Config) : null;
  } catch {
    return null;
  }
}

async function cognito(region: string, target: string, body: object): Promise<any> {
  const r = await fetch(`https://cognito-identity.${region}.amazonaws.com/`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-amz-json-1.1', 'X-Amz-Target': `AWSCognitoIdentityService.${target}` },
    body: JSON.stringify(body),
  });
  if (!r.ok) throw new Error(`Cognito ${target} failed (${r.status})`);
  return r.json();
}

/** Listen-only: the dashboard identity may subscribe to kohra/dash/* and nothing else. */
export async function connectLive(cfg: Config, onMessage: (topic: string, payload: unknown) => void, onStatus: (s: string) => void) {
  const { IdentityId } = await cognito(cfg.region, 'GetId', { IdentityPoolId: cfg.identityPoolId });
  const sign = async () => {
    const { Credentials: c } = await cognito(cfg.region, 'GetCredentialsForIdentity', { IdentityId });
    const creds: Credentials = { accessKeyId: c.AccessKeyId, secretKey: c.SecretKey, sessionToken: c.SessionToken };
    return presignIotUrl(cfg.iotEndpoint, cfg.region, creds);
  };
  let signed = await sign();
  const renew = () => void sign().then((u) => (signed = u)).catch(() => undefined);
  const client = mqtt.connect(signed, {
    clientId: `kohra-dash-${IdentityId}`, // the IAM role requires exactly this id
    reconnectPeriod: 3000,
    protocolVersion: 4,
    transformWsUrl: () => signed,
  });
  // a signed URL is only good for a few minutes, so keep a fresh one ready for the next reconnect
  const timer = setInterval(renew, 4 * 60_000);
  client.on('connect', () => {
    onStatus('Live: connected to AWS IoT Core');
    client.subscribe(['kohra/dash/incidents', 'kohra/dash/decisions'], { qos: 0 });
  });
  client.on('reconnect', () => {
    onStatus('Live: reconnecting');
    renew();
  });
  client.on('error', (e) => onStatus(`Live: ${e.message}`));
  client.on('message', (topic, payload) => {
    try {
      onMessage(topic, JSON.parse(payload.toString()));
    } catch {
      /* a bad message is ignored */
    }
  });
  return () => {
    clearInterval(timer);
    client.end(true);
  };
}
