/**
 * The facts Claude's text may quote (#1144): every number in a FACTS JSON with
 * what it counts. The twin of `AllowedFacts.kt` in `android/core/shared`; the
 * keys and their units are the phones' FACTS keys, so one golden pins both.
 */
import {
  AFTER_WINDOW,
  BPM,
  DAYS,
  HOURS,
  KILOMETRES,
  METRES,
  MILES,
  MILLISECONDS,
  MINUTES,
  MONTHS,
  PERCENT,
  paceSeconds,
  type Quantity,
  type QuantityKind,
  type QuantityUnit,
  quantitiesIn,
  RATIO,
  RUNS,
  restates,
  SEC_PER_KM,
  SEC_PER_MI,
  SECONDS,
  samePace,
  WEEKS,
  YEARS,
} from './quantities';

export const DATE = /\d{4}-\d{2}-\d{2}/g;
export const CLOCK = /\d{1,2}:\d{2}(?::\d{2})?/g;

/** "zone 2", "Z4", "zones 1-2", "zone two": zone indices are labels, not computed numbers. */
export const ZONE_REF =
  /\b(?:(?:zones?|z)\s?[1-5](?:\s?(?:-|–|to|and)\s?[1-5])?|zones?\s(?:one|two|three|four|five)(?:\s(?:to|and)\s(?:one|two|three|four|five))?)\b/gi;

/**
 * Names that contain digits but are not numbers: VO2max, 5K / 10K races and the
 * 80/20 balance of easy and hard running.
 */
export const NAMED = /\bVO2(?:\s?max)?\b|\b(?:5|10)\s?k\b|\b80\s?\/\s?20\b(?!\s?\/)/gi;

/** The unit Daniels splits are given in; the split itself is still checked. */
export const PER_400M = /\bper\s400\s?m\b/gi;

const MONTH_NAMES = [
  'Jan',
  'Feb',
  'Mar',
  'Apr',
  'May',
  'Jun',
  'Jul',
  'Aug',
  'Sep',
  'Oct',
  'Nov',
  'Dec',
];
const MONTH = `(${MONTH_NAMES.join('|')})(?:uary|ruary|ch|il|e|y|ust|t|tember|ober|ember)?`;

/** Dates in words: "1 November", "1st Nov 2026" and "November 1, 2026". */
export const WRITTEN_DATES: readonly RegExp[] = [
  new RegExp(`\\b(\\d{1,2})(?:st|nd|rd|th)?\\s${MONTH}\\b(?:,?\\s(\\d{4}))?`, 'g'),
  new RegExp(`\\b${MONTH}\\s(\\d{1,2})(?:st|nd|rd|th)?\\b(?:,?\\s(\\d{4}))?`, 'g'),
];

/** The distance a clock time is a pace over: "4:38 per km", "4:38/mi", "1:51 per 400 m". */
const PER_DISTANCE =
  /^\s?(?:min(?:utes?)?\s?)?(?:\/|per\s|an?\s)\s?(?:(km|kilomet(?:re|er))|(mi|mile)|(400\s?m(?:et(?:re|er)s)?))\b/i;

/**
 * Text facts whose numbers may be quoted: they are written by the engine from its
 * own numbers. Numbers inside any other string (ids, labels) are not facts.
 */
const NUMERIC_TEXT_KEYS: ReadonlySet<string> = new Set([
  'steps',
  'title',
  'week_focus',
  'adaptations',
  'today_reasons',
  'safety_stop',
  'explanation',
]);

/** The keys of a metric's FACTS that are in the metric's own unit. */
const METRIC_VALUE_KEYS: ReadonlySet<string> = new Set([
  'value',
  'from',
  'to',
  'delta',
  'first',
  'last',
  'lowest',
  'highest',
]);

/** The unit each FACTS key counts in; a key that is not here is a bare score (CTL, VDOT, load). */
const KEY_UNITS: ReadonlyMap<string, QuantityUnit> = new Map([
  ['duration_min', MINUTES],
  ['hr_zone_minutes', MINUTES],
  ['avg_hr_bpm', BPM],
  ['max_hr_bpm', BPM],
  ['elevation_gain_m', METRES],
  ['aerobic_decoupling_pct', PERCENT],
  ['intensity_factor', RATIO],
  ['acwr', RATIO],
  ['runs', RUNS],
  ['week', WEEKS],
  ['weeks_total', WEEKS],
  ['age_days', DAYS],
  ['days', DAYS],
]);

/** The metric catalogue's unit keys; scores are not here. */
const METRIC_UNITS: ReadonlyMap<string, QuantityUnit> = new Map([
  ['ratio', RATIO],
  ['percent', PERCENT],
  ['bpm', BPM],
  ['ms', MILLISECONDS],
  ['hours', HOURS],
  ['seconds', SECONDS],
  ['secPerKm', SEC_PER_KM],
  ['secPerMi', SEC_PER_MI],
  ['km', KILOMETRES],
  ['mi', MILES],
  ['weeks', WEEKS],
]);

/** A metric series' range ("4w", "3m", "1y") as the period the text may name. */
const RANGE_UNITS: ReadonlyMap<string, QuantityUnit> = new Map([
  ['w', WEEKS],
  ['m', MONTHS],
  ['y', YEARS],
]);

/** "4:38" or "1:02:03" in seconds. */
const clockSeconds = (clock: string) =>
  clock.split(':').reduce((sum, part) => sum * 60 + Number(part), 0);

export class AllowedFacts {
  private readonly quantities: Array<{ value: number; unit: QuantityUnit | null }> = [];
  private readonly clocks = new Set<string>();
  private readonly splits = new Set<string>();
  private readonly dates = new Set<string>();
  private readonly distanceUnit: string | null;

  constructor(facts: unknown) {
    const unit = (facts as { distance_unit?: unknown } | null)?.distance_unit;
    this.distanceUnit = typeof unit === 'string' ? unit : null;
    this.walk(facts, null, null);
  }

  private walk(e: unknown, key: string | null, metricUnit: string | null): void {
    if (Array.isArray(e)) {
      // How many sessions today has is a fact too.
      if ((key === 'today' || key === 'planned_today') && e.length > 0) {
        this.quantities.push({ value: e.length, unit: RUNS });
      }
      for (const v of e) this.walk(v, key, metricUnit);
    } else if (typeof e === 'object' && e !== null) {
      const own = 'metric' in e && 'unit' in e && typeof e.unit === 'string' ? e.unit : null;
      for (const [k, v] of Object.entries(e)) this.walk(v, k, metricUnit ?? own);
    } else if (typeof e === 'string') {
      this.text(e, key);
    } else if (typeof e === 'number') {
      this.quantities.push({ value: e, unit: this.unitOf(key, metricUnit) });
    }
  }

  private unitOf(key: string | null, metricUnit: string | null): QuantityUnit | null {
    if (key === null) return null;
    if (key === 'distance' || key === 'week_distance') {
      return METRIC_UNITS.get(this.distanceUnit ?? '') ?? null;
    }
    if (metricUnit !== null && METRIC_VALUE_KEYS.has(key)) {
      return METRIC_UNITS.get(metricUnit) ?? null;
    }
    return KEY_UNITS.get(key) ?? null;
  }

  private text(content: string, key: string | null): void {
    for (const [date] of content.matchAll(DATE)) this.dates.add(date);
    const clocks = key === 'per_400m' ? this.splits : this.clocks;
    for (const [clock] of content.matchAll(CLOCK)) clocks.add(clock);
    if (key === 'range') {
      const unit = RANGE_UNITS.get(content.slice(-1));
      const count = Number.parseFloat(content.slice(0, -1));
      if (unit && Number.isFinite(count)) this.quantities.push({ value: count, unit });
    }
    if (key !== null && NUMERIC_TEXT_KEYS.has(key)) {
      this.quantities.push(...quantitiesIn(content.replace(DATE, ' ').replace(CLOCK, ' ')));
    }
  }

  holdsIsoDate(date: string): boolean {
    return this.dates.has(date);
  }

  /** True when `stated` is one of the facts, or the year of one of its dates. */
  holds(stated: Quantity): boolean {
    if (this.quantities.some((fact) => restates(stated, fact))) return true;
    const pace = paceSeconds(stated);
    if (pace !== null) return this.holdsPace(pace, stated.unit?.kind);
    return stated.unit === null && [...this.dates].some((d) => d.slice(0, 4) === stated.text);
  }

  /** True when a pace written in minutes ("5 min/km") is a clock time of the facts ("5:00") over that distance. */
  private holdsPace(seconds: number, kind: QuantityKind | undefined): boolean {
    const same = (clock: string) => samePace(clockSeconds(clock), seconds);
    if (kind === 'pacePerLap') return [...this.splits].some(same);
    const unit = kind === 'pacePerKm' ? 'km' : 'mi';
    return (this.distanceUnit ?? unit) === unit && [...this.clocks].some(same);
  }

  /**
   * True when the clock time at `start` of `text` is a fact over the distance it
   * names ("4:38 per km" is not "per mile").
   */
  holdsClock(clock: string, text: string, start: number): boolean {
    const end = start + clock.length;
    const per = PER_DISTANCE.exec(text.slice(end, end + AFTER_WINDOW));
    if (!per) return this.clocks.has(clock) || this.splits.has(clock);
    if (per[3]) return this.splits.has(clock);
    if (this.distanceUnit !== null && this.distanceUnit !== (per[1] ? 'km' : 'mi')) return false;
    return this.clocks.has(clock);
  }

  /** True when a date in words (a {@link WRITTEN_DATES} match) is one of the facts' dates. */
  holdsWrittenDate(written: RegExpMatchArray): boolean {
    const [, a, b, year] = written;
    const monthFirst = !/^\d/.test(a);
    const month = MONTH_NAMES.indexOf(monthFirst ? a : b) + 1;
    const day = (monthFirst ? b : a).padStart(2, '0');
    const end = `-${String(month).padStart(2, '0')}-${day}`;
    return [...this.dates].some((d) => d.endsWith(end) && (!year || d.startsWith(year)));
  }
}
