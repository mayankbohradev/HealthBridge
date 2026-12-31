import {DurableObject} from 'cloudflare:workers';

// One live outbound WebSocket. Health requests and replies exist only in memory.
export class PhoneRelay extends DurableObject {
  pending = new Map();
  get phone() {
    return this.ctx.getWebSockets().find(ws => ws.readyState === WebSocket.OPEN);
  }

  async fetch(request) {
    if (request.headers.get('Upgrade') === 'websocket') {
      const [client, server] = Object.values(new WebSocketPair());
      for (const old of this.ctx.getWebSockets()) {
        this.disconnected(old);
        old.close(1000, 'Device replaced');
      }
      this.ctx.acceptWebSocket(server);
      return new Response(null, {status:101, webSocket:client});
    }
    const command = await request.json();
    const ws = this.phone;
    if (!ws) return Response.json({status:503});
    if (this.pending.size >= 10) return Response.json({status:429});
    const id = crypto.randomUUID();
    return new Promise(resolve => {
      const finish = data => {
        if (!this.pending.delete(id)) return;
        clearTimeout(timer);
        resolve(Response.json(data));
      };
      const timer = setTimeout(()=>finish({status:504}), ['delete_nutrition_log','log_caffeine_free_day','save_beverage_profile','get_bedtime_forecast','get_prediction_accuracy','log_caffeine_event','log_daily_check_in','log_workout_rpe','get_wellness_snapshot','compute_wellness_report'].includes(command.name) ? 42000 : 22000);
      this.pending.set(id,{ws,finish});
      try { ws.send(JSON.stringify({...command,id})); }
      catch { finish({status:503}); }
    });
  }

  webSocketMessage(ws, data) {
    if (typeof data !== 'string' || data.length > 512000) return ws.close(1009, 'Size limit');
    let reply;
    try { reply=JSON.parse(data); } catch { return ws.close(1003,'JSON required'); }
    const item = this.pending.get(reply?.id);
    if (item && item.ws === ws) item.finish(reply);
  }
  disconnected(ws) {
    for (const entry of this.pending.values()) if (entry.ws === ws) entry.finish({status:503});
  }
  webSocketClose(ws) { this.disconnected(ws); if (ws.readyState !== WebSocket.CLOSED) ws.close(1000,"Closed"); }
  webSocketError(ws) { this.disconnected(ws); }
}

export function relay(env) {
  return env.BRIDGE.get(env.BRIDGE.idFromName('phone-'+env.DEVICE_SHA256));
}
export async function ask(env, command) {
  const r = await relay(env).fetch('https://internal/request', {method:'POST',body:JSON.stringify(command)});
  if (!r.ok) return {status:503};
  return r.json();
}
export async function digest(text) {
  const bytes = new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(text)));
  return Array.from(bytes,n=>n.toString(16).padStart(2,'0')).join('');
}
