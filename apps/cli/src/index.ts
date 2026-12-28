import { Command } from 'commander';
import pc from 'picocolors';
import pkg from '../package.json' with { type: 'json' };
import { analyzeCommand } from './commands/analyze';
import { checkInCommand } from './commands/check-in';
import { connectCommand } from './commands/connect';
import { doctorCommand } from './commands/doctor';
import { nextCommand } from './commands/next';
import { pacePlanCommand } from './commands/pace-plan';
import { pacesCommand } from './commands/paces';
import { planCommand } from './commands/plan';
import { planMarkCommand, planProgressCommand } from './commands/plan-progress';
import { planReplanCommand, planUndoReplanCommand } from './commands/plan-replan';
import { predictCommand } from './commands/predict';
import { disconnectCommand, profileCommand } from './commands/profile';
import { prsCommand } from './commands/prs';
import { racesListCommand, racesOverrideCommand } from './commands/races';
import { shoesCommand } from './commands/shoes';
import { syncCommand } from './commands/sync';
import { timeTrialAddCommand } from './commands/time-trial';
import { wellnessAddCommand } from './commands/wellness';
import { errorMsg } from './ui';

/** Global flags, populated by the preAction hook before any command runs. */
const globals = { verbose: false };

/** Wrap an async action so failures print cleanly and set a non-zero exit code. */
function run<A extends unknown[]>(fn: (...args: A) => Promise<void>) {
  return (...args: A): void => {
    fn(...args).catch((err: unknown) => {
      if (globals.verbose && err instanceof Error) {
        console.error(pc.red(`✗ ${err.name}: ${err.message}`));
        if (err.stack) console.error(pc.dim(err.stack));
        if (err.cause) console.error(pc.dim(`caused by: ${String(err.cause)}`));
      } else {
        errorMsg(err instanceof Error ? err.message : String(err));
        errorMsg('(re-run with --verbose for a stack trace)');
      }
      process.exitCode = 1;
    });
  };
}

const program = new Command();

program
  .name('stride')
  .description('Your Strava agentic coach — analyze workouts, get your next one, and build a plan.')
  .version(pkg.version)
  .option(
    '--now <iso>',
    'pin the reference clock (ISO-8601) for reproducible output; also STRIDE_NOW',
  )
  .option('--verbose', 'print full stack traces on error')
  .hook('preAction', (thisCommand) => {
    const opts = thisCommand.opts<{ now?: string; verbose?: boolean }>();
    if (opts.now) process.env.STRIDE_NOW = opts.now;
    globals.verbose = Boolean(opts.verbose);
    if (opts.verbose && !process.env.STRIDE_LOG) process.env.STRIDE_LOG = 'debug';
  });

program
  .command('connect')
  .description('Authorize Stride with your Strava account (local OAuth)')
  .action(run(connectCommand));

program
  .command('sync')
  .description('Import your Strava activities into the local store')
  .option('--pages <n>', 'number of activity pages to fetch (200/page)')
  .option('--full', 'fetch streams for more recent activities')
  .option('--rebuild', 'force a full re-download and rebuild of the training-load history')
  .option('--backfill', 'force a history backfill (older activities), ignoring the watermark')
  .option('--reconcile', 'remove locally stored activities that were deleted on Strava')
  .action(
    run(
      (opts: {
        pages?: string;
        full?: boolean;
        rebuild?: boolean;
        backfill?: boolean;
        reconcile?: boolean;
      }) => syncCommand(opts),
    ),
  );

program
  .command('analyze')
  .description('Analyze a workout (most recent by default)')
  .argument('[id]', 'activity id to analyze')
  .option('--demo', 'use bundled demo data (no credentials needed)')
  .option('--note <text>', 'how you feel (screened for safety red flags, e.g. "chest pain")')
  .option('--json', 'output machine-readable JSON')
  .action(
    run((id: string | undefined, opts: { demo?: boolean; json?: boolean; note?: string }) =>
      analyzeCommand({ ...opts, id }),
    ),
  );

program
  .command('next')
  .description('Suggest your next workout based on current form')
  .option('--demo', 'use bundled demo data (no credentials needed)')
  .option('--note <text>', 'how you feel (screened for safety red flags, e.g. "chest pain")')
  .option('--rhr <bpm>', "this morning's resting HR: saved as today's check-in (demo: not saved)")
  .option(
    '--temp <c>',
    "today's air temperature, °C: heat-adjusts target paces (use with --dewpoint)",
  )
  .option('--dewpoint <c>', "today's dew point, °C (use with --temp; not above the temperature)")
  .option('--json', 'output machine-readable JSON')
  .action(
    run(
      (opts: {
        demo?: boolean;
        json?: boolean;
        note?: string;
        rhr?: string;
        temp?: string;
        dewpoint?: string;
      }) => nextCommand(opts),
    ),
  );

const wellness = program
  .command('wellness')
  .description('Morning check-ins: resting HR (plus optional HRV and sleep) that feed readiness');

wellness
  .command('add')
  .description("Record a check-in (one per day; a second entry replaces the day's first)")
  .requiredOption('--rhr <bpm>', 'resting heart rate, bpm (25-150)')
  .option('--hrv <ms>', 'heart-rate variability (RMSSD), ms')
  .option('--sleep <hours>', 'hours slept last night')
  .option('--date <date>', 'the check-in day (YYYY-MM-DD, default today)')
  .option('--json', 'output machine-readable JSON')
  .action(
    run((opts: { rhr: string; hrv?: string; sleep?: string; date?: string; json?: boolean }) =>
      wellnessAddCommand(opts),
    ),
  );

program
  .command('check-in')
  .description(
    'The illness you told Stride in a --note: show what it holds, answer again, delete it, or say that a clinician cleared you',
  )
  .argument('[action]', 'answer | delete | cleared (omit to see what holds today)')
  .argument('[answer]', 'answer: none | above_neck | systemic | cardiac')
  .option('--confirm <words>', 'cleared: the words the command asks for')
  .action(
    run((action: string | undefined, answer: string | undefined, opts: { confirm?: string }) =>
      checkInCommand(action, answer, opts),
    ),
  );

const timeTrial = program
  .command('time-trial')
  .description('Solo all-out time trials: a VDOT source alongside races');

timeTrial
  .command('add')
  .description('Record a time trial (the same effort recorded twice is stored once)')
  .requiredOption('--distance <m>', 'distance in metres (1500-44300)')
  .requiredOption('--time <m:ss>', 'finish time, m:ss or h:mm:ss (3.5-300 min)')
  .option('--date <date>', 'the day of the effort (YYYY-MM-DD, default today)')
  .option('--altitude <m>', 'altitude of the effort, metres (normalised to sea level)')
  .option('--temp <c>', 'air temperature, °C')
  .option('--dewpoint <c>', 'dew point, °C (with --temp, heat is normalised)')
  .option('--note <text>', 'a note to keep with the effort')
  .option('--json', 'output machine-readable JSON')
  .action(
    run(
      (opts: {
        distance: string;
        time: string;
        date?: string;
        altitude?: string;
        temp?: string;
        dewpoint?: string;
        note?: string;
        json?: boolean;
      }) => timeTrialAddCommand(opts),
    ),
  );

program
  .command('shoes')
  .description("Shoe mileage against each shoe's retirement distance (warns at 90%)")
  .option('--demo', 'use bundled demo data (no credentials needed)')
  .option('--set-limit <id-and-km...>', "set a shoe's retirement distance: --set-limit <id> <km>")
  .option('--json', 'output machine-readable JSON')
  .action(
    run((opts: { demo?: boolean; setLimit?: string[]; json?: boolean }) => shoesCommand(opts)),
  );

program
  .command('races')
  .description(
    'List detected races with score and reasons; `races confirm <id>` / `races reject <id>` override',
  )
  .argument('[action]', 'confirm | reject (omit to list)')
  .argument('[id]', 'activity id to confirm or reject')
  .option('--demo', 'use bundled demo data (read-only; overrides are not saved)')
  .option('--all', 'also list possible races below the detection threshold')
  .option('--json', 'output machine-readable JSON')
  .action(
    run(
      async (
        action: string | undefined,
        id: string | undefined,
        opts: { demo?: boolean; all?: boolean; json?: boolean },
      ) => {
        if (action === undefined || action === 'list') return racesListCommand(opts);
        if (action === 'confirm') return racesOverrideCommand('confirmed', id, opts);
        if (action === 'reject') return racesOverrideCommand('rejected', id, opts);
        throw new Error(`Unknown races action "${action}" (expected confirm or reject).`);
      },
    ),
  );

program
  .command('plan')
  .description(
    'Generate a periodized training plan; `plan progress` / `plan mark <date> done|skipped|unlink` track it',
  )
  .argument('[action]', 'progress | mark (omit to generate a plan)')
  .argument('[date]', 'mark: the session date (YYYY-MM-DD) or key (YYYY-MM-DD.<index>)')
  .argument('[status]', 'mark: done | skipped | unlink')
  .option('--index <n>', "mark: which of the day's sessions (default: the first)")
  .option('--demo', 'use bundled demo data (no credentials needed)')
  .option('--build', 'a no-race "build my fitness" plan from your recent training (4-16 weeks)')
  .option('--race <race>', 'goal race: 5k | 10k | half | marathon | custom')
  .option('--distance-m <m>', 'custom race distance in meters (with --race custom)')
  .option(
    '--goal-time <time>',
    'goal finish time (h:mm:ss or mm:ss): rated against your fitness; sets race pace (and a marathon goal VDOT)',
  )
  .option('--run-days <n>', 'days a week you can run, 3-7 (saved with a race goal)')
  .option(
    '--long-run-day <day>',
    'long-run day: mon..sun or 1-7 (1 = Monday; saved with a race goal)',
  )
  .option(
    '--extra-long-runs',
    'marathon: allow up to 3 long runs of 28-32 km when your training is ready for them; they cost more recovery (saved with the goal)',
  )
  .option('--no-extra-long-runs', 'marathon: back to the normal long runs')
  .option('--weeks <n>', 'plan length in weeks (default 8; 4-16 with --build)')
  .option('--start <date>', 'plan start date (YYYY-MM-DD)')
  .option('--date <date>', 'goal race date (YYYY-MM-DD)')
  .option('--note <text>', 'how you feel (screened for safety red flags, e.g. "chest pain")')
  .option('--ics <file>', 'also write the plan as a calendar file (.ics) for Google/Apple Calendar')
  .option(
    '--fit-workouts <dir>',
    'also write a Garmin FIT workout file per session with steps into <dir> (copy to GARMIN/NewFiles on the watch); with --week, only that week',
  )
  .option(
    '--replan',
    'rebuild the rest of the saved plan from your current VDOT and recent runs (past days are kept)',
  )
  .option('--reason <text>', 'with --replan: why you are re-planning (saved with the plan)')
  .option('--undo-replan', 'restore the plan the last --replan replaced (one level of undo)')
  .option('--week <n>', 'print only this week of the plan')
  .option('--miles', 'show distances and paces in miles (also in the --ics calendar)')
  .option('--json', 'output machine-readable JSON')
  .action(
    run(
      async (
        action: string | undefined,
        date: string | undefined,
        status: string | undefined,
        opts: {
          demo?: boolean;
          build?: boolean;
          ics?: string;
          fitWorkouts?: string;
          race?: string;
          distanceM?: string;
          goalTime?: string;
          runDays?: string;
          longRunDay?: string;
          extraLongRuns?: boolean;
          weeks?: string;
          start?: string;
          date?: string;
          json?: boolean;
          note?: string;
          index?: string;
          replan?: boolean;
          reason?: string;
          undoReplan?: boolean;
          week?: string;
          miles?: boolean;
        },
      ) => {
        // PLAN-031: re-plan the rest of the saved plan, or undo the last re-plan.
        if (action === undefined && opts.replan && opts.undoReplan) {
          throw new Error('Choose one of --replan and --undo-replan.');
        }
        if (action === undefined && opts.replan) return planReplanCommand(opts);
        if (action === undefined && opts.undoReplan) return planUndoReplanCommand(opts);
        // PLAN-030: `plan progress` and `plan mark` share the plan command's flags.
        if (action === undefined) return planCommand(opts);
        if (action === 'progress') return planProgressCommand(opts);
        if (action === 'mark') return planMarkCommand(date, status, opts);
        throw new Error(`Unknown plan action "${action}" (expected progress or mark).`);
      },
    ),
  );

program
  .command('predict')
  .description('Estimate 5k/10k/half/marathon times and rate your goal time (estimates)')
  .option('--demo', 'use bundled demo data (no credentials needed)')
  .option('--json', 'output machine-readable JSON')
  .action(run((opts: { demo?: boolean; json?: boolean }) => predictCommand(opts)));

program
  .command('paces')
  .description(
    'Your Daniels training paces (E/M/T/I/R per km or mile and per 400 m) and where the VDOT came from',
  )
  .option('--demo', 'use bundled demo data (no credentials needed)')
  .option('--miles', 'show paces per mile instead of per km')
  .option('--json', 'output machine-readable JSON')
  .action(run((opts: { demo?: boolean; json?: boolean; miles?: boolean }) => pacesCommand(opts)));

program
  .command('pace-plan')
  .description(
    'Race-day target splits per km/mile (even or negative, hill- and heat-adjusted) and the taper TSB check',
  )
  .option('--demo', 'use bundled demo data and a demo rolling course (no credentials needed)')
  .option('--strategy <strategy>', 'even | negative (default even)')
  .option('--gpx <file>', 'course GPX file: hill-adjusts the splits by its elevation profile')
  .option(
    '--target <time>',
    'target finish time, M:SS or H:MM:SS (default: goal time, else predicted)',
  )
  .option(
    '--temp <c>',
    'race-day air temperature, °C: heat-adjusts the target (use with --dewpoint)',
  )
  .option('--dewpoint <c>', 'race-day dew point, °C (use with --temp)')
  .option('--miles', 'show mile splits instead of km')
  .option('--json', 'output machine-readable JSON')
  .action(
    run(
      (opts: {
        demo?: boolean;
        json?: boolean;
        strategy?: string;
        gpx?: string;
        target?: string;
        temp?: string;
        dewpoint?: string;
        miles?: boolean;
      }) => pacePlanCommand(opts),
    ),
  );

program
  .command('doctor')
  .description('Preflight: show tooling, configured credentials, and what runs offline')
  .action(run(doctorCommand));

program
  .command('prs')
  .description('Personal records per standard distance (400 m to marathon) with PR history')
  .option('--demo', 'use bundled demo data (no Strava needed)')
  .option('--json', 'output machine-readable JSON')
  .action(run((opts: { demo?: boolean; json?: boolean }) => prsCommand(opts)));

program
  .command('profile')
  .description('Show your athlete profile and anchors')
  .option('--json', 'output machine-readable JSON')
  .option('--screen', 'run the PAR-Q readiness screening (interactive terminal only)')
  .action(run((opts: { json?: boolean; screen?: boolean }) => profileCommand(opts)));

program
  .command('disconnect')
  .description('Remove local Strava tokens')
  .option('--purge', 'also delete all local activities, profile, and plan')
  .action(run((opts: { purge?: boolean }) => disconnectCommand(opts)));

program.parseAsync(process.argv).catch((err: unknown) => {
  errorMsg(err instanceof Error ? err.message : String(err));
  process.exitCode = 1;
});

if (process.argv.length <= 2) {
  console.log(
    pc.dim('Run `stride --help` to see available commands, or try `stride analyze --demo`.'),
  );
}
