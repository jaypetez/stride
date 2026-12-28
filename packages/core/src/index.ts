/**
 * @stride/core — Stride's shared domain logic: the deterministic sports-science
 * engine, the Strava client, the local store, and the Claude coach. Every app
 * (CLI, API, web, MCP) is a thin adapter over this package.
 */

import pkg from '../package.json' with { type: 'json' };

export * from './app-state';
export * from './check-in';
export * from './coach/index';
export * from './config';
export * from './demo/routes';
export * from './fixtures';
export * from './kept-check-in';
export * from './log';
export * from './metrics/index';
export * from './metrics-view';
export * from './pace-plan-view';
export * from './paces-view';
export * from './plan-disruption-view';
export * from './plan-goal';
export * from './plan-progress-view';
export * from './plan-replan-view';
export * from './plan-view-data';
export * from './predictions-view';
export * from './races';
export * from './science/index';
export * from './shoes/index';
export * from './store/index';
export * from './strava/index';
export * from './sync';
export * from './time-trials';
export * from './vdot-history-view';

/** The release version (all @stride packages share one fixed version group). */
export const STRIDE_CORE_VERSION: string = pkg.version;
