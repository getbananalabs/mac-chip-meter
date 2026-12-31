'use strict';
// Free space and throughput of the startup disk and of external volumes.
const fs = require('fs');
const path = require('path');

const HISTORY_LENGTH = 60;
const SPACE_INTERVAL_MS = 10000;
const MOUNTS = '/Volumes';
// The writable half of the startup disk. The system half is read-only and nearly constant in size.
const STARTUP = '/System/Volumes/Data';
const GB = 1e9; // Decimal, like Finder.
const MB = 1e6;

function startupName() {
  try {
    const isStartup = (name) => {
      try { return fs.readlinkSync(path.join(MOUNTS, name)) === '/'; } catch { return false; }
    };
    return fs.readdirSync(MOUNTS).find(isStartup) || 'Macintosh HD';
  } catch {
    return 'Macintosh HD';
  }
}

/** Parses `mount`: the startup disk plus writable volumes that Finder shows. */
function parseMounts(text) {
  const mounts = [];
  for (const line of text.split('\n')) {
    const match = line.match(/^\/dev\/(\w+) on (.+) \(([^()]*)\)$/);
    if (!match) continue;
    const [, device, mountPoint, options] = match;
    const flags = options.split(', ');
    if (mountPoint === STARTUP) mounts.unshift({ device, name: startupName(), startup: true });
    else if (path.dirname(mountPoint) === MOUNTS && !flags.includes('nobrowse') && !flags.includes('read-only')) {
      mounts.push({ device, name: path.basename(mountPoint), startup: false });
    }
  }
  return mounts;
}

/** Parses `df -kP` into bytes per device. APFS volumes share free space, so the total is what this volume could use. */
function parseSpace(text) {
  const space = new Map();
  for (const line of text.split('\n')) {
    const match = line.match(/^\/dev\/(\w+)\s+\d+\s+(\d+)\s+(\d+)\s/);
    if (match) space.set(match[1], { free: match[3] * 1024, total: (Number(match[2]) + Number(match[3])) * 1024 });
  }
  return space;
}

const APFS_COUNTERS = { read: /"Bytes read from block device"=(\d+)/, write: /"Bytes written to block device"=(\d+)/ };
const DRIVE_COUNTERS = { read: /"Bytes \(Read\)"=(\d+)/, write: /"Bytes \(Write\)"=(\d+)/ };

/** Parses `ioreg` into bytes read and written since startup per device. */
function parseCounters(text, patterns) {
  const counters = new Map();
  for (const node of text.split(/^\+-o /m).slice(1)) {
    const device = node.match(/"BSD Name" = "(\w+)"/);
    const read = node.match(patterns.read);
    const write = node.match(patterns.write);
    if (device && read && write) counters.set(device[1], { read: Number(read[1]), write: Number(write[1]) });
  }
  return counters;
}

const container = (device) => device.match(/^disk\d+/)[0];

class DiskReader {
  constructor(run) {
    this.run = run;
    this.disks = [];
    this.spaceReadAt = -Infinity;
    this.previous = new Map();
    this.previousAt = 0;
    this.history = new Map();
  }

  /** The startup disk always comes first, so a limit of 1 leaves only that. */
  async read(limit, withActivity) {
    const now = performance.now();
    if (now - this.spaceReadAt >= SPACE_INTERVAL_MS) {
      this.disks = await this.readSpace();
      this.spaceReadAt = now;
    }
    if (withActivity) await this.readActivity();
    return this.disks.slice(0, limit).map(({ device, name, free, total }) => {
      const { read, write } = this.history.get(device) || { read: [], write: [] };
      return { name, free: Number((free / GB).toFixed(1)), total: Number((total / GB).toFixed(1)), read, write };
    });
  }

  async readSpace() {
    const [mounts, df] = await Promise.all([this.run('/sbin/mount', []), this.run('/bin/df', ['-kP'])]);
    const space = parseSpace(df);
    return parseMounts(mounts)
      .filter(({ device }) => space.has(device))
      .map((mount) => ({ ...mount, ...space.get(mount.device) }))
      .sort((a, b) => b.startup - a.startup || b.total - a.total);
  }

  async readActivity() {
    const counters = await this.readCounters();
    const now = performance.now();
    const seconds = (now - this.previousAt) / 1000;
    for (const { device } of this.disks) {
      const after = counters.get(device);
      const before = this.previous.get(device) || after;
      if (!this.history.has(device)) this.history.set(device, { read: [], write: [] });
      for (const [direction, series] of Object.entries(this.history.get(device))) {
        const bytes = Math.max(0, after[direction] - before[direction]);
        series.push(Number((bytes / MB / seconds).toFixed(1)));
        if (series.length > HISTORY_LENGTH) series.shift();
      }
    }
    for (const device of this.history.keys()) if (!counters.has(device)) this.history.delete(device);
    this.previous = counters;
    this.previousAt = now;
  }

  /** APFS counts per volume. Other file systems fall back to the whole drive. */
  async readCounters() {
    const volumes = parseCounters(
      await this.run('/usr/sbin/ioreg', ['-r', '-c', 'AppleAPFSVolume', '-d', '1', '-w', '0']),
      APFS_COUNTERS,
    );
    const counters = new Map();
    let drives;
    for (const { device, startup } of this.disks) {
      if (startup) {
        // The system, swap and data volumes together are what people know as one disk.
        const sum = { read: 0, write: 0 };
        for (const [volume, bytes] of volumes) {
          if (container(volume) !== container(device)) continue;
          sum.read += bytes.read;
          sum.write += bytes.write;
        }
        counters.set(device, sum);
      } else if (volumes.has(device)) {
        counters.set(device, volumes.get(device));
      } else {
        drives = drives || parseCounters(
          await this.run('/usr/sbin/ioreg', ['-r', '-c', 'IOBlockStorageDriver', '-d', '2', '-l', '-w', '0']),
          DRIVE_COUNTERS,
        );
        counters.set(device, drives.get(container(device)) || { read: 0, write: 0 });
      }
    }
    return counters;
  }
}

module.exports = { DiskReader };
