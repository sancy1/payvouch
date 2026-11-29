import assert from 'node:assert/strict';
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';

import { EXECUTION_STATES } from './states.js';

function root(): string {
  let dir = dirname(fileURLToPath(import.meta.url));
  while (!existsSync(join(dir, 'conformance'))) {
    const parent = dirname(dir);
    if (parent === dir) throw new Error('repository root not found');
    dir = parent;
  }
  return dir;
}

test('execution states match the specification', () => {
  const rows = readFileSync(join(root(), 'specification', 'lifecycle-execution.csv'), 'utf8')
    .split(/\r?\n/)
    .slice(1)
    .filter((line) => line.length > 0)
    .map((line) => line.split(','));
  const spec = new Set(rows.flatMap((cells) => [cells[0], cells[2]]));
  assert.deepEqual([...spec].sort(), [...EXECUTION_STATES].sort());
});

test('shared scenarios are visible', () => {
  const files = readdirSync(join(root(), 'conformance', 'scenarios')).filter((f) => /^C-\d{3}\.yaml$/.test(f));
  assert.equal(files.length, 16);
});
