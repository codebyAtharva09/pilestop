/** @type {import('jest').Config} */
module.exports = {
  preset: 'ts-jest',
  // every worker compiles the Cedar WebAssembly engine; with many workers a small machine runs out of memory ("Commit wasm code space")
  maxWorkers: 2,
  testEnvironment: 'node',
  setupFiles: ['<rootDir>/test/setup.ts'],
  testMatch: ['<rootDir>/test/**/*.test.ts'],
  transform: { '^.+\\.ts$': ['ts-jest', { diagnostics: { ignoreCodes: [151001] } }] },
};
