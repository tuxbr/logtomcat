import { highlight, levelClass, matches, pickDefaultFile, todayLogName } from './log-format';

describe('log-format', () => {
  it('levelClass', () => {
    expect(levelClass('18-Dec-2026 14:05:43.998 SEVERE [x] y')).toBe('sev');
    expect(levelClass('2026-12-18 14:05:43 ERROR algo')).toBe('sev');
    expect(levelClass('18-Dec-2026 14:05:43.998 WARNING [x] y')).toBe('warn');
    expect(levelClass('x WARN y')).toBe('warn');
    expect(levelClass('18-Dec-2026 14:05:43.998 INFO [x] y')).toBe('');
    expect(levelClass('\tat x')).toBe('');
  });

  it('highlight sem diferenciar maiúsculas', () =>
    expect(highlight('Erro NULL aqui', 'null', false)).toEqual([
      { text: 'Erro ', hit: false },
      { text: 'NULL', hit: true },
      { text: ' aqui', hit: false },
    ]));

  it('highlight trata texto como literal', () =>
    expect(highlight('a.b axb', 'a.b', false)).toEqual([
      { text: 'a.b', hit: true },
      { text: ' axb', hit: false },
    ]));

  it('highlight com regex', () =>
    expect(highlight('SEVERE e WARNING', 'SEVERE|WARNING', true)).toEqual([
      { text: 'SEVERE', hit: true },
      { text: ' e ', hit: false },
      { text: 'WARNING', hit: true },
    ]));

  it('highlight com regex inválida não quebra', () =>
    expect(highlight('a(b', '(', true)).toEqual([{ text: 'a(b', hit: false }]));

  it('highlight sem termo ou com regex que casa vazio devolve a linha inteira', () => {
    expect(highlight('abc', '', false)).toEqual([{ text: 'abc', hit: false }]);
    expect(highlight('abc', 'x*', true)).toEqual([{ text: 'abc', hit: false }]);
  });

  it('matches: literal, regex, vazio e regex inválida', () => {
    expect(matches('Erro a.b', 'A.B', false)).toBe(true);
    expect(matches('Erro axb', 'a.b', false)).toBe(false);
    expect(matches('SEVERE x', 'warn|severe', true)).toBe(true);
    expect(matches('info', 'warn|severe', true)).toBe(false);
    expect(matches('qualquer', '', false)).toBe(true);
    expect(matches('qualquer', '(', true)).toBe(true);
  });

  it('todayLogName usa a data local', () =>
    expect(todayLogName(new Date(2026, 0, 5, 23, 59))).toBe('catalina.2026-01-05.log'));

  it('pickDefaultFile prefere catalina.out, depois hoje, depois o primeiro', () => {
    const f = (...n: string[]) => n.map((name) => ({ name, size: 1, lastModified: 1 }));
    const today = 'catalina.2026-12-18.log';
    expect(pickDefaultFile(f(today, 'catalina.out', 'catalina.2026-12-17.log'), today)).toBe('catalina.out');
    expect(pickDefaultFile(f(today, 'catalina.2026-12-17.log'), today)).toBe(today);
    expect(pickDefaultFile(f('catalina.2026-12-17.log', 'catalina.out'), today)).toBe('catalina.out');
    expect(pickDefaultFile(f('catalina.2026-12-17.log'), today)).toBe('catalina.2026-12-17.log');
    expect(pickDefaultFile([], today)).toBeNull();
  });
});
