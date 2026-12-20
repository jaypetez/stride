import type { Mode } from '../App';
import { Card } from './Card';
import { PoweredByStrava } from './PoweredByStrava';

const REPO = 'https://github.com/jaypetez/stride/blob/main';

/**
 * You: me and my settings (NAV-010). The data mode and theme also stay in the
 * header (the theme switch only there); here they sit with the links to how Stride works and the licences.
 */
export function YouSection({ demo, onMode }: { demo: boolean; onMode: (mode: Mode) => void }) {
  return (
    <div className="grid">
      <Card title="Settings" icon="user" wide>
        <dl className="settings-list">
          <div>
            <dt id="you-data-mode">Data</dt>
            <dd>
              <fieldset className="mode-toggle" aria-labelledby="you-data-mode">
                <button
                  type="button"
                  className={demo ? 'active' : ''}
                  aria-pressed={demo}
                  onClick={() => onMode('demo')}
                >
                  Demo season
                </button>
                <button
                  type="button"
                  className={!demo ? 'active' : ''}
                  aria-pressed={!demo}
                  onClick={() => onMode('live')}
                >
                  Synced data
                </button>
              </fieldset>
            </dd>
          </div>
          <div>
            <dt>Theme</dt>
            <dd className="muted">
              Light, dark or your system's setting: the switch in the header.
            </dd>
          </div>
        </dl>
        <p className="muted">
          Sync, your profile and your goal race are set from the CLI for now:{' '}
          <code>stride connect</code>, <code>stride sync</code>, <code>stride profile</code> and{' '}
          <code>stride plan --race &lt;distance&gt;</code>.
        </p>
      </Card>
      <Card title="About" icon="steps" wide>
        <ul className="link-list">
          <li>
            <a href={`${REPO}/docs/science/daniels.md`} target="_blank" rel="noreferrer">
              Methods: how Stride works out every number
            </a>
          </li>
          <li>
            <a href={`${REPO}/THIRD_PARTY_NOTICES.md`} target="_blank" rel="noreferrer">
              Licences
            </a>
          </li>
        </ul>
        <p className="muted you-attribution">
          Activity data from Strava. <PoweredByStrava />
        </p>
      </Card>
    </div>
  );
}
