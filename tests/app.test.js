// Run: node --test tests/app.test.js
"use strict";
const test = require("node:test");
const assert = require("node:assert");
const { fa, probe } = require("../app.js");

test("fa converts Latin digits to Persian", () => {
  assert.strictEqual(fa(5), "۵");
  assert.strictEqual(fa(94), "۹۴");
});

test("probe retries the favicon on the same host after a network error", async () => {
  const seen = [];
  global.fetch = async (url) => {
    seen.push(url);
    if (url === "https://x.com/") throw new TypeError("Load failed");
    return { ok: true };
  };
  const result = await probe("https://x.com/");
  assert.deepStrictEqual(seen, ["https://x.com/", "https://x.com/favicon.ico"]);
  assert.strictEqual(result.ok, true);
  assert.strictEqual(result.via, "favicon");
  assert.strictEqual(result.first_error, "network_error");
});

test("probe reports a browser network error, not a raw TypeError", async () => {
  global.fetch = async () => { throw new TypeError("Load failed"); };
  const result = await probe("https://x.com/");
  assert.strictEqual(result.ok, false);
  assert.strictEqual(result.attempts, 2);
  assert.strictEqual(result.error, "network_error");
  assert.strictEqual(result.browser_error, "TypeError: Load failed");
});
