// Mocha's 2 s default times out heavy browser test suites; match the 120 s Node test timeout
// and keep Karma's WebSocket ping/activity timeouts aligned for long synchronous JS loops.
config.client = config.client || {};
config.client.mocha = Object.assign({}, config.client.mocha, { timeout: 120000 });
config.pingTimeout = 120000;
config.browserNoActivityTimeout = 120000;
config.browserDisconnectTimeout = 120000;
