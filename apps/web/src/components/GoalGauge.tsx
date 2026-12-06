import type { GoalAssessment } from '@stride/core/science';
import { formatRaceTime } from '../format';

/** Gauge scale: VDOT improvement the goal needs, −4% (already faster) to +10%. */
const MIN = -0.04;
const MAX = 0.1;
/** Band edges mirror core's GOAL_REALISTIC/STRETCH_MAX_IMPROVEMENT (2% / 6%). */
const REALISTIC = 0.02;
const STRETCH = 0.06;
const W = 320;
const H = 44;
const BAR_Y = 14;
const BAR_H = 12;

const x = (pct: number) => ((Math.min(MAX, Math.max(MIN, pct)) - MIN) / (MAX - MIN)) * W;

/**
 * Goal-time gauge (RACE-014): where the goal sits on a realistic / stretch /
 * unrealistic scale of the VDOT improvement it needs. Core computes the rating
 * and the numbers; this only draws them. The rating is also printed as text
 * and the SVG's title/desc carry a full text alternative, so nothing relies on
 * colour or on seeing the marker.
 */
export function GoalGauge({ assessment }: { assessment: GoalAssessment }) {
  const a = assessment;
  if (a.rating === null || a.improvementPct === undefined) return null;
  const pct = Math.round(a.improvementPct * 1000) / 10;
  const gap = a.gapSec ?? 0;
  const desc =
    `Goal ${formatRaceTime(a.goalTimeSec ?? 0)} is rated ${a.rating}: it needs VDOT ${a.requiredVdot} ` +
    `(${pct >= 0 ? '+' : ''}${pct}% on the current ${a.currentVdot}); the current estimate is ` +
    `${formatRaceTime(a.predictedTimeSec ?? 0)}` +
    (gap > 0
      ? `, ${formatRaceTime(gap)} slower than the goal.`
      : ', already at or faster than the goal.') +
    ' Bands: realistic up to +2%, stretch up to +6%, unrealistic beyond.';
  const mx = x(a.improvementPct);
  return (
    <div className="goal-gauge">
      <svg
        viewBox={`0 0 ${W} ${H}`}
        className="goal-gauge-svg"
        role="img"
        aria-labelledby="goal-gauge-title"
        aria-describedby="goal-gauge-desc"
      >
        <title id="goal-gauge-title">Goal feasibility gauge</title>
        <desc id="goal-gauge-desc">{desc}</desc>
        <rect className="band realistic" x={0} y={BAR_Y} width={x(REALISTIC)} height={BAR_H} />
        <rect
          className="band stretch"
          x={x(REALISTIC)}
          y={BAR_Y}
          width={x(STRETCH) - x(REALISTIC)}
          height={BAR_H}
        />
        <rect
          className="band unrealistic"
          x={x(STRETCH)}
          y={BAR_Y}
          width={W - x(STRETCH)}
          height={BAR_H}
        />
        <path
          className="goal-marker"
          d={`M${mx - 6},2 L${mx + 6},2 L${mx},${BAR_Y + 2} Z`}
          data-rating={a.rating}
        />
        <line className="goal-marker-line" x1={mx} x2={mx} y1={BAR_Y} y2={BAR_Y + BAR_H} />
      </svg>
      <div className="goal-gauge-legend" aria-hidden="true">
        <span>Realistic</span>
        <span>Stretch</span>
        <span>Unrealistic</span>
      </div>
    </div>
  );
}
