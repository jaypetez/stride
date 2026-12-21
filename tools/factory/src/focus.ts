import type { Phase } from './types.ts';

/**
 * The phase the factory is currently focused on. The dispatcher only hands out
 * issues in this phase or earlier (unless `--any-phase`), and the seeder parks
 * everything later in Status=Backlog. Move the factory forward by changing this
 * one line: to 'Next' once the solo app v1 (MVP) ships. The Groups phases
 * (P0–P6, Later) stay parked until the plan says otherwise.
 */
export const FOCUS_PHASE: Phase = 'MVP';
