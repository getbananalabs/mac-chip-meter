'use strict';
// What the panel shows. Edit config.json while the agent runs; the phone follows within a second.
const fs = require('fs');
const path = require('path');

const FILE = process.env.CONFIG || path.join(__dirname, '..', 'config.json');
const CHOICES = {
  gpu: ['hidden', 'number', 'strip', 'large'],
  disks: ['hidden', 'list', 'dots', 'activity'],
  diskLimit: [1, 2, 3],
  brightness: ['display', 'phone'],
};
const DEFAULTS = Object.freeze({
  gpu: 'strip', // hidden | number | strip | large
  cpuHistory: true,
  apps: true,
  disks: 'hidden', // hidden | list | dots | activity
  diskLimit: 1, // 1 is the startup disk only, up to 3 adds external volumes
  temperature: true,
  fans: true,
  power: true,
  network: true,
  memoryPressure: true, // appears only while memory is running short
  brightness: 'display', // display follows the display of the Mac, phone keeps the setting of the phone
  sound: true, // Banana Labs Connected, played when the cable is connected
});

function validate(input) {
  const config = { ...DEFAULTS };
  for (const [key, value] of Object.entries(input)) {
    if (!(key in DEFAULTS)) console.error(`config.json: unknown option "${key}"`);
    else if (CHOICES[key] ? !CHOICES[key].includes(value) : typeof value !== 'boolean') {
      console.error(`config.json: "${key}" must be ${CHOICES[key] ? CHOICES[key].join(', ') : 'true or false'}`);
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
