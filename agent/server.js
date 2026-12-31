'use strict';
// Samples CPU, GPU and memory load on a Mac and serves it to a phone over USB.
// The server only listens on loopback; `adb reverse` makes it reachable from the phone.
const { execFile, spawn } = require('child_process');
const fs = require('fs');
const http = require('http');
const os = require('os');
const path = require('path');
const readline = require('readline');
const { readConfig } = require('./config');
const { DiskReader } = require('./disks');
const { NetworkReader } = require('./network');

const PORT = Number(process.env.PORT) || 8765;
const HISTORY_LENGTH = 60;
const SAMPLE_INTERVAL_MS = 1000;
const TUNNEL_INTERVAL_MS = 5000;
const TOP_APPS = 5;
const GIB = 1024 ** 3;

const ADB = [process.env.ADB, '/opt/homebrew/bin/adb', '/usr/local/bin/adb',
  path.join(os.homedir(), 'Library/Android/sdk/platform-tools/adb')].find((p) => p && fs.existsSync(p));

const run = (command, args) => new Promise((resolve) => {
  execFile(command, args, { timeout: 5000, maxBuffer: 1 << 24 }, (error, stdout) => resolve(error ? '' : stdout));
});
const sysctl = async (name) => (await run('/usr/sbin/sysctl', ['-n', name])).trim();
const round = (value, digits = 1) => (Number.isFinite(value) ? Number(value.toFixed(digits)) : null);
const numberFrom = (text, pattern) => {
  const match = text.match(pattern);
  return match ? Number(match[1]) : null;
};
const readGpu = () => run('/usr/sbin/ioreg', ['-r', '-c', 'IOAccelerator', '-d', '1', '-w', '0']);

/** Groups logical cores by cluster. The high nibble of a cluster id is the die on multi-die chips. */
async function readClusters() {
  const levelNames = [await sysctl('hw.perflevel0.name'), await sysctl('hw.perflevel1.name')];
  const tree = await run('/usr/sbin/ioreg', ['-p', 'IODeviceTree', '-r', '-n', 'cpus', '-l', '-w', '0']);
  const clusters = new Map();
  for (const node of tree.split(/\+-o cpu(?=\d+@)/).slice(1)) {
    const core = numberFrom(node, /"logical-cpu-id" = (\d+)/);
    const type = node.match(/"cluster-type" = <"(\w)">/);
    const idHex = node.match(/"cluster-id" = <([0-9a-f]{2})/);
    if (core === null || !type || !idHex) continue;
    const id = parseInt(idHex[1], 16);
    const level = type[1] === 'P' ? 0 : 1; // "P" always marks the fastest cores of the chip.
    if (!clusters.has(id)) clusters.set(id, { die: id >> 4, level, name: levelNames[level], cores: [] });
    clusters.get(id).cores.push(core);
  }
  if (!clusters.size) return [{ die: 0, level: 0, name: 'CPU', cores: os.cpus().map((_, i) => i) }];
  return [...clusters.values()].sort((a, b) => a.die - b.die || a.level - b.level);
}

async function readMachine() {
  return {
    chip: (await sysctl('machdep.cpu.brand_string')).replace(/^Apple /, ''),
    gpuCores: numberFrom(await readGpu(), /"gpu-core-count" = (\d+)/) || 0,
    memoryTotal: os.totalmem() / GIB,
    clusters: await readClusters(),
  };
}

let previousCpus = os.cpus();
function readCpu() {
  const cpus = os.cpus();
  const total = (cpu) => Object.values(cpu.times).reduce((sum, t) => sum + t, 0);
  let busy = 0;
  let all = 0;
  const cores = cpus.map((cpu, i) => {
    const elapsed = total(cpu) - total(previousCpus[i]);
    const active = elapsed - (cpu.times.idle - previousCpus[i].times.idle);
    busy += active;
    all += elapsed;
    return elapsed > 0 ? Math.round((100 * active) / elapsed) : 0;
  });
  previousCpus = cpus;
  return { load: all > 0 ? round((100 * busy) / all) : 0, cores };
}

/** Same definition as "Memory Used" in Activity Monitor: app + wired + compressed. */
async function readMemory() {
  const [stats, pressure] = await Promise.all([run('/usr/bin/vm_stat', []), sysctl('kern.memorystatus_vm_pressure_level')]);
  const pageSize = numberFrom(stats, /page size of (\d+)/);
  if (!pageSize) return { used: null, pressure: null };
  const pages = (name) => numberFrom(stats, new RegExp(`${name}:\\s+(\\d+)`)) || 0;
  const used = pages('Anonymous pages') - pages('Pages purgeable') + pages('Pages wired down') + pages('Pages occupied by compressor');
  return { used: round((used * pageSize) / GIB), pressure: { 1: 'normal', 2: 'elevated', 4: 'critical' }[pressure] || null };
}

const SPOTLIGHT = /^(mds|mds_stores|mdworker.*|mdsync)$/;
function appName(processName) {
  if (SPOTLIGHT.test(processName)) return 'Spotlight';
  return processName.replace(/ Helper.*$/, '').replace(/ \(.*\)$/, '');
}

/** Processes merged into apps, busiest first. `cores` is how many full cores an app keeps busy. */
async function readTopApps() {
  const usage = new Map();
  for (const line of (await run('/bin/ps', ['-Aceo', 'pcpu=,comm='])).split('\n')) {
    const match = line.match(/^\s*([\d.,]+)\s+(.+?)\s*$/);
    if (!match || match[2] === 'ps' || match[2].startsWith('(')) continue;
    const name = appName(match[2]);
    usage.set(name, (usage.get(name) || 0) + Number(match[1].replace(',', '.')) / 100);
  }
  return [...usage].sort((a, b) => b[1] - a[1]).slice(0, TOP_APPS).map(([name, cores]) => ({ name, cores: round(cores) }));
}

let sensors = {};
function watchSensors() {
  const child = spawn(path.join(__dirname, 'sensors'), [], { stdio: ['ignore', 'pipe', 'ignore'] });
  child.on('error', () => {}); // Not built: the panel simply hides these values.
  readline.createInterface({ input: child.stdout }).on('line', (line) => {
    try { sensors = JSON.parse(line); } catch { /* Ignore a partial line. */ }
  });
  child.on('close', () => { sensors = {}; setTimeout(watchSensors, 30000); });
  process.once('exit', () => child.kill());
}

const networkReader = new NetworkReader(run);
const diskReader = new DiskReader(run);
function readDisks() {
  const { disks, diskLimit } = readConfig();
  return disks === 'hidden' ? [] : diskReader.read(diskLimit, disks !== 'list');
}

let machine;
let latest = null;
const history = { cpu: [], gpu: [] };
const remember = (series, value) => {
  series.push(value);
  if (series.length > HISTORY_LENGTH) series.shift();
};

async function sample() {
  const [gpu, memory, apps, disks, network] = await Promise.all([
    readGpu(), readMemory(), readTopApps(), readDisks(), networkReader.read(),
  ]);
  latest = { cpu: readCpu(), gpu: { load: numberFrom(gpu, /"Device Utilization %"=(\d+)/) }, memory, apps, disks, network, sensors };
  remember(history.cpu, latest.cpu.load);
  remember(history.gpu, latest.gpu.load);
}

async function sampleForever() {
  for (;;) {
    const started = Date.now();
    try { await sample(); } catch (error) { console.error(error); }
    await new Promise((resolve) => setTimeout(resolve, Math.max(100, SAMPLE_INTERVAL_MS - (Date.now() - started))));
  }
}

/** Repeated on purpose: the tunnel disappears whenever the cable is unplugged. */
const openTunnel = () => ADB && run(ADB, ['-d', 'reverse', `tcp:${PORT}`, `tcp:${PORT}`]);

async function main() {
  machine = await readMachine();
  watchSensors();
  sampleForever();
  openTunnel();
  setInterval(openTunnel, TUNNEL_INTERVAL_MS);
  if (!ADB) console.error('adb not found; set ADB to its path.');
  http.createServer((request, response) => {
    const ready = request.url === '/data' && latest;
    response.writeHead(ready ? 200 : request.url === '/data' ? 503 : 404, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
    response.end(ready ? JSON.stringify({ display: readConfig(), machine, latest, history }) : '{}');
  }).listen(PORT, '127.0.0.1', () => console.log(`Listening on http://127.0.0.1:${PORT}/data`));
}

for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => process.exit(0));
main();
