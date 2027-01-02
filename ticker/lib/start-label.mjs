/**
 * When a game starts, in the viewer's own timezone: "7:00 PM" today,
 * "Sun 7:00 PM" within the week, "Feb 21" beyond it.
 *
 * The time alone read as today: a starred team's next game, seven weeks off,
 * sat on Home as "7:05 AM".
 */

const DAY = 24 * 60 * 60 * 1000;

const midnight = (d) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();

export function startLabel(ev, { clockFmt = '12', now = Date.now(), locale = [] } = {}) {
  if (!ev?.start) return '';
  const d = new Date(ev.start);
  if (Number.isNaN(d.getTime())) return '';
  // Rounded, because a day with a clock change is 23 or 25 hours long.
  const days = Math.round((midnight(d) - midnight(new Date(now))) / DAY);
  if (days > 6 || days < -6) return d.toLocaleDateString(locale, { month: 'short', day: 'numeric' });
  const time = d.toLocaleTimeString(locale, clockFmt === '24'
    ? { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }
    : { hour: 'numeric', minute: '2-digit' });
  return days === 0 ? time : `${d.toLocaleDateString(locale, { weekday: 'short' })} ${time}`;
}
