'use strict';
// What the panel shows. Edit config.json while the agent runs; the phone follows within a second.
const fs = require('fs');
const path = require('path');

const FILE = process.env.CONFIG || path.join(__dirname, '..', 'config.json');
const GPU_SIZES = ['hidden', 'strip', 'large'];
const DEFAULTS = Object.freeze({
  gpu: 'strip', // hidden | strip | large
  cpuHistory: true,
  apps: true,
  temperature: true,
  fans: true,
  memoryPressure: true,
});

function validate(input) {
  const config = { ...DEFAULTS };
  for (const [key, value] of Object.entries(input)) {
    if (!(key in DEFAULTS)) console.error(`config.json: unknown option "${key}"`);
    else if (key === 'gpu' ? !GPU_SIZES.includes(value) : typeof value !== 'boolean') {
      console.error(`config.json: "${key}" must be ${key === 'gpu' ? GPU_SIZES.join(', ') : 'true or false'}`);
    } else config[key] = value;
  }
  return config;
}

let current = DEFAULTS;
let loadedVersion = null;

/** Returns the current options. A broken file keeps the last valid ones. */
function readConfig() {
  let version = 'missing';
  try { version = String(fs.statSync(FILE).mtimeMs); } catch { /* No file: defaults. */ }
  if (version === loadedVersion) return current;
  loadedVersion = version;
  try {
    current = version === 'missing' ? DEFAULTS : validate(JSON.parse(fs.readFileSync(FILE, 'utf8')));
  } catch (error) {
    console.error(`config.json was not applied: ${error.message}`);
  }
  return current;
}

module.exports = { readConfig };
