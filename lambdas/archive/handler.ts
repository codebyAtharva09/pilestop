import { DynamoDBClient, ScanCommand, type ScanCommandInput } from '@aws-sdk/client-dynamodb';
import { PutObjectCommand, S3Client } from '@aws-sdk/client-s3';
import { unmarshall } from '@aws-sdk/util-dynamodb';
import { publicDecision } from '../shared/public';
import type { Decision } from '../shared/types';

const HOUR_MS = 3_600_000;
const pad = (n: number) => String(n).padStart(2, '0');

/** The whole previous UTC hour, and the S3 key it is stored under. */
export function hourWindow(nowMs: number) {
  const to = Math.floor(nowMs / HOUR_MS) * HOUR_MS;
  const from = to - HOUR_MS;
  const d = new Date(from);
  return { from, to, key: `decisions/${d.getUTCFullYear()}/${pad(d.getUTCMonth() + 1)}/${pad(d.getUTCDate())}/${pad(d.getUTCHours())}.ndjson` };
}

export type ArchiveDeps = {
  decisionsBetween(from: number, to: number): Promise<Decision[]>;
  put(key: string, body: string): Promise<void>;
  now(): number;
};

/**
 * Copies the previous hour's decision log (same anonymous view as the public API) to S3, one JSON object per line.
 * The bucket deletes files after 7 days, the same as the table. Runs hourly; an empty hour writes nothing.
 */
export async function archiveHour(deps: ArchiveDeps): Promise<number> {
  const { from, to, key } = hourWindow(deps.now());
  const rows = (await deps.decisionsBetween(from, to)).map(publicDecision).sort((a, b) => a.ts - b.ts);
  if (rows.length === 0) return 0;
  await deps.put(key, rows.map((r) => JSON.stringify(r)).join('\n') + '\n');
  return rows.length;
}

export const handler = async () => {
  const dynamo = new DynamoDBClient({ region: process.env.AWS_REGION });
  const s3 = new S3Client({ region: process.env.AWS_REGION });
  return archiveHour({
    decisionsBetween: async (from, to) => {
      const out: Decision[] = [];
      let key: ScanCommandInput['ExclusiveStartKey'];
      do {
        const r = await dynamo.send(new ScanCommand({
          TableName: process.env.TABLE_DECISIONS, ExclusiveStartKey: key,
          FilterExpression: 'tsDevice >= :a AND tsDevice < :b', ExpressionAttributeValues: { ':a': { S: String(from) }, ':b': { S: String(to) } },
        }));
        out.push(...(r.Items ?? []).map((i) => unmarshall(i) as Decision));
        key = r.LastEvaluatedKey;
      } while (key);
      return out;
    },
    put: async (k, body) => { await s3.send(new PutObjectCommand({ Bucket: process.env.ARCHIVE_BUCKET, Key: k, Body: body, ContentType: 'application/x-ndjson' })); },
    now: () => Date.now(),
  });
};
