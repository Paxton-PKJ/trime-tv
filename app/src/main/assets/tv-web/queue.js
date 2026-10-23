// SPDX-License-Identifier: GPL-3.0-or-later
export class RequestError extends Error {
  constructor(code, data = {}) { super(data.error || data.status || 'NETWORK'); this.code = code; this.data = data; }
}

export async function request(path, token, body) {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 6000);
  try {
    const response = await fetch(path, {
      method: body === undefined ? 'GET' : 'POST', cache: 'no-store', credentials: 'omit',
      headers: {Authorization: `Bearer ${token}`, ...(body === undefined ? {} : {'Content-Type': 'application/json'})},
      body: body === undefined ? undefined : JSON.stringify(body), signal: controller.signal,
    });
    const data = await response.json();
    if (!response.ok) throw new RequestError(response.status, data);
    return data;
  } finally { clearTimeout(timeout); }
}

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
export const isRejected = error => error instanceof RequestError && [400, 413, 429].includes(error.code);

/** Only one write in flight, including retry/reconciliation. No persisted tokens or commands. */
export class CommandQueue {
  constructor(client, {transport = request, wait = sleep, now = () => Date.now()} = {}) {
    this.client = client; this.transport = transport; this.wait = wait; this.now = now;
    this.seq = client.nextSeq; this.tail = Promise.resolve(); this.closed = false; this.lastWrite = -Infinity;
  }
  close() { this.closed = true; }
  checkOpen() { if (this.closed) throw new RequestError(409, {error: 'ENDED'}); }
  matches(state) {
    return state.active === true && state.sessionId === this.client.sessionId && state.generation === this.client.generation;
  }
  async state() {
    this.checkOpen();
    const state = await this.transport('/api/state', this.client.clientToken);
    this.checkOpen();
    if (!this.matches(state)) { this.close(); throw new RequestError(409, {error: 'STALE_SESSION'}); }
    return state;
  }
  submit(type, text) {
    const operation = this.tail.then(() => this.execute(type, text));
    this.tail = operation.catch(() => {});
    return operation;
  }
  async execute(type, text) {
    this.checkOpen();
    const body = {sessionId: this.client.sessionId, generation: this.client.generation, seq: this.seq, type,
      ...(text === undefined ? {} : {text})};
    try {
      let result;
      for (let attempt = 0; attempt < 2; attempt++) {
        await this.wait(Math.max(0, 150 - (this.now() - this.lastWrite)));
        this.checkOpen();
        this.lastWrite = this.now();
        try {
          result = await this.transport('/api/command', this.client.clientToken, body);
          break;
        } catch (error) {
          // A definite HTTP rejection must never be retried blindly.
          if (error instanceof RequestError && error.code < 500) throw error;
          if (attempt === 1) {
            const state = await this.state();
            if (state.lastSeq !== body.seq || state.lastStatus !== 'COMMITTED') {
              throw new RequestError(409, {error: 'UNCERTAIN'});
            }
            result = {seq: body.seq, status: 'COMMITTED'};
          }
        }
      }
      this.checkOpen();
      if (result?.seq !== body.seq || !['COMMITTED', 'DUPLICATE'].includes(result?.status)) {
        throw new RequestError(409, {error: 'UNCERTAIN'});
      }
      this.seq++;
      return result;
    } catch (error) {
      if (!isRejected(error)) this.close();
      throw error;
    }
  }
}
