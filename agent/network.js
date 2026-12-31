'use strict';
// Download and upload speed from the byte counters of the network interfaces.
const MEGABYTE = 1e6;

class NetworkReader {
  constructor(run) {
    this.run = run;
    this.previous = null;
  }

  /** Speeds in MB/s since the last call, or null when they are not known yet. */
  async read() {
    const current = parse(await this.run('/usr/sbin/netstat', ['-ibn']));
    current.time = Date.now();
    const previous = this.previous;
    this.previous = current;
    if (!previous) return null;
    const seconds = (current.time - previous.time) / 1000;
    const speed = (key) => (current[key] - previous[key]) / seconds / MEGABYTE;
    const [down, up] = [speed('received'), speed('sent')];
    // Counters start over when an interface reconnects.
    return down >= 0 && up >= 0 ? { down, up } : null;
  }
}

/** Adds up the physical interfaces. A VPN runs through one of them, so counting it would double its traffic. */
function parse(table) {
  const total = { received: 0, sent: 0 };
  for (const line of table.split('\n')) {
    const columns = line.trim().split(/\s+/);
    if (!/^en\d+$/.test(columns[0]) || !columns[2].startsWith('<Link')) continue;
    // The address column can be missing, so count from the end: in-bytes, out-packets, errors, out-bytes, collisions.
    total.received += Number(columns.at(-5));
    total.sent += Number(columns.at(-2));
  }
  return total;
}

module.exports = { NetworkReader };
