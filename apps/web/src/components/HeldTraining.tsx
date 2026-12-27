import {
  CHECK_IN_EMERGENCY,
  CHECK_IN_UNREADABLE,
  CHECK_IN_UNREADABLE_EMERGENCY,
  CLEARED_CONFIRM,
  CLEARED_TEXT,
  CLEARED_TITLE,
  HOLD_ENDS_CLEARED,
  NO_RUNNING_FOR_NOW,
  PAUSED_FOR_NOW,
} from '@stride/core/hold-words';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { api } from '../api';
import { ErrorText } from './ErrorText';

/**
 * What a kept illness check-in (#1279) leaves of training, and the way out: "Delete my
 * answer", or for a stop the apps' clearance question. Live only. It never says what was
 * reported. Nothing while no answer holds.
 */
export function HeldTraining({ onEnded }: { onEnded: () => void }) {
  const [asking, setAsking] = useState(false);
  const question = useRef<HTMLParagraphElement>(null);
  const opener = useRef<HTMLButtonElement>(null);
  const asked = useRef(false);
  // The pressed button goes away at each step, and focus would go with it.
  useEffect(() => {
    if (asking) question.current?.focus();
    else if (asked.current) opener.current?.focus();
    asked.current = asking;
  }, [asking]);
  const { data, error } = useQuery({
    queryKey: ['held-training'],
    queryFn: () => api.heldTraining(false),
  });
  const stopped = data?.training === 'stopped';
  const end = useMutation({
    mutationFn: async (): Promise<unknown> => (stopped ? api.confirmCleared() : api.deleteAnswer()),
    onSuccess: () => {
      setAsking(false);
      onEnded();
    },
  });
  if (error) return <ErrorText error={error} />;
  if (!data?.training) return null;
  if (data.unreadable) {
    return (
      <section className="flag flag-stop held-training" aria-label="Health check-in">
        <p>{CHECK_IN_UNREADABLE}</p>
        <p>{CHECK_IN_UNREADABLE_EMERGENCY}</p>
        <p>
          On your computer: <code>stride check-in answer</code>
        </p>
      </section>
    );
  }
  const line = stopped
    ? `${PAUSED_FOR_NOW} ${HOLD_ENDS_CLEARED}`
    : data.training === 'rest'
      ? `${NO_RUNNING_FOR_NOW} Your training is eased until the end of ${data.until}.`
      : `Easy running only. Your training is eased until the end of ${data.until}.`;
  const ask = stopped
    ? { open: 'A clinician has cleared me', title: CLEARED_TITLE, text: CLEARED_TEXT }
    : {
        open: 'Delete my answer',
        title: 'Delete your answer?',
        text: 'Stride forgets your answer and goes back to your plan today, without the recovery days.',
      };
  return (
    <section
      className={`flag ${stopped ? 'flag-stop' : 'flag-warn'} held-training`}
      aria-label="Health check-in"
    >
      <p>{line}</p>
      {stopped && <p>{CHECK_IN_EMERGENCY}</p>}
      {asking ? (
        <>
          <p ref={question} tabIndex={-1}>
            <strong>{ask.title}</strong>
          </p>
          <p>{ask.text}</p>
          <div className="actions">
            <button
              type="button"
              className="btn"
              disabled={end.isPending}
              onClick={() => end.mutate()}
            >
              {stopped ? CLEARED_CONFIRM : 'Delete'}
            </button>
            <button type="button" className="btn" onClick={() => setAsking(false)}>
              Cancel
            </button>
          </div>
        </>
      ) : (
        <button ref={opener} type="button" className="btn" onClick={() => setAsking(true)}>
          {ask.open}
        </button>
      )}
      {end.error && <ErrorText error={end.error} />}
    </section>
  );
}
