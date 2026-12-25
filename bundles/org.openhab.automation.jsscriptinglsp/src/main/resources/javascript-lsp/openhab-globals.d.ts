declare global {
  const actions: typeof import("openhab").actions;
  const cache: typeof import("openhab").cache;
  const environment: typeof import("openhab").environment;
  const items: typeof import("openhab").items;
  const log: typeof import("openhab").log;
  const osgi: typeof import("openhab").osgi;
  const rules: typeof import("openhab").rules;
  const things: typeof import("openhab").things;
  const time: typeof import("openhab").time;
  const triggers: typeof import("openhab").triggers;
  const utils: typeof import("openhab").utils;
  const Quantity: typeof import("openhab").Quantity;

  function require(moduleName: "openhab"): typeof import("openhab");

  namespace NodeJS {
    interface Timeout {}
  }
}

export {};
