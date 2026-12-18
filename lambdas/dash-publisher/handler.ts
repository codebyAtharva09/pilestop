import { IotPublish } from '../shared/aws';
import type { IotPublisher } from '../shared/ports';

export type IncidentEvent = { detail: Record<string, unknown> };

/**
 * EventBridge bus "kohra" -> MQTT topic kohra/dash/incidents, so the dashboard (subscribed over
 * WebSocket with its own identity pool) shows incident changes as they happen.
 */
export async function publishIncident(iot: IotPublisher, ev: IncidentEvent): Promise<void> {
  await iot.publish('kohra/dash/incidents', ev.detail, { qos: 0 });
}

export const handler = (ev: IncidentEvent) => publishIncident(new IotPublish(), ev);
