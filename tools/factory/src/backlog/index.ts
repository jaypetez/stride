import type { WorkstreamBacklog } from '../types.ts';
import { backlog as andf } from './andf.ts';
import { backlog as andx } from './andx.ts';
import { backlog as aud } from './aud.ts';
import { backlog as chat } from './chat.ts';
import { backlog as cloud } from './cloud.ts';
import { backlog as coach } from './coach.ts';
import { backlog as engine } from './engine.ts';
import { backlog as gov } from './gov.ts';
import { backlog as integ } from './integ.ts';
import { backlog as ios } from './ios.ts';
import { backlog as later } from './later.ts';
import { backlog as map } from './map.ts';
import { backlog as mvp } from './mvp.ts';
import { backlog as nav } from './nav.ts';
import { backlog as plan } from './plan.ts';
import { backlog as qa } from './qa.ts';
import { backlog as race } from './race.ts';
import { backlog as rel } from './rel.ts';
import { backlog as rvp } from './rvp.ts';
import { backlog as sec } from './sec.ts';
import { backlog as social } from './social.ts';

/** All workstreams, in Project display order. `MVP` first (current focus), `LATER` last. */
export const BACKLOG: WorkstreamBacklog[] = [
  mvp,
  gov,
  cloud,
  social,
  chat,
  integ,
  engine,
  coach,
  andf,
  andx,
  qa,
  sec,
  rel,
  aud,
  race,
  plan,
  ios,
  map,
  nav,
  rvp,
  later,
];
