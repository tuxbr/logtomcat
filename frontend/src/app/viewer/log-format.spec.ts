import {
  compilePattern,
  countBySeverity,
  filterBySeverity,
  highlight,
  highlightWithPattern,
  levelClass,
  logSeverity,
  matches,
  pickDefaultFile,
  todayLogName,
} from './log-format';

describe('log-format', () => {
  it('levelClass', () => {
    expect(levelClass('18-Dec-2026 14:05:43.998 SEVERE [x] y')).toBe('sev');
    expect(levelClass('2026-12-18 14:05:43 ERROR algo')).toBe('sev');
    expect(levelClass('18-Dec-2026 14:05:43.998 WARNING [x] y')).toBe('warn');
    expect(levelClass('x WARN y')).toBe('warn');
    expect(levelClass('18-Dec-2026 14:05:43.998 INFO [x] y')).toBe('info');
    expect(levelClass('\tat x')).toBe('');
  });

  it('logSeverity reconhece ERROR/SEVERE/FATAL, WARN/WARNING e INFO no cabeçalho', () => {
    expect(logSeverity('18-Dec-2026 14:05:43.998 SEVERE [x] falha')).toBe('ERROR');
    expect(logSeverity('2026-12-18 14:05:43 ERROR [main] falha')).toBe('ERROR');
    expect(logSeverity('2026-12-18 14:05:43 [FATAL] queda')).toBe('ERROR');
    expect(logSeverity('ERROR: sem data')).toBe('ERROR');
    expect(logSeverity('18-Dec-2026 14:05:43.998 WARNING [x] aviso')).toBe('WARN');
    expect(logSeverity('2026-12-18 14:05:43  WARN 1 --- [main] aviso')).toBe('WARN');
    expect(logSeverity('2026-12-18 14:05:43  INFO 1 --- [main] subiu')).toBe('INFO');
    // primeiro nível do cabeçalho prevalece sobre menções no corpo
    expect(logSeverity('2026-12-18 14:05:43 INFO resposta com ERROR 500')).toBe('INFO');
    expect(logSeverity('2026-12-18 14:05:43 DEBUG detalhe')).toBeNull();
    expect(logSeverity('\tat br.isgh.App.main(App.java:10)')).toBeNull();
  });

  it('logSeverity ignora a caixa do nível entre colchetes ou logo após a data', () => {
    expect(logSeverity('2026-12-25 23:03:02.462498+00:00 [info] <0.343817.0> connection')).toBe('INFO');
    expect(logSeverity('2026-12-25 23:03:02.462498+00:00 [warning] <0.1.0> aviso')).toBe('WARN');
    expect(logSeverity('2026/12/25 23:03:02 [Error] 7#7: falha')).toBe('ERROR');
    expect(logSeverity('2026-12-25T23:03:02Z info subiu')).toBe('INFO');
    expect(logSeverity('2026-12-25 23:03:02 [debug] detalhe')).toBeNull();
    // o primeiro nível prevalece, qualquer que seja a caixa
    expect(logSeverity('2026-12-25 23:03:02 [info] resposta com ERROR 500')).toBe('INFO');
    expect(logSeverity('2026-12-25 23:03:02 INFO resposta [error]')).toBe('INFO');
  });

  it('logSeverity não confunde palavras do texto com nível', () => {
    expect(logSeverity('Error: boom')).toBeNull();
    expect(logSeverity('Caused by: java.io.IOException: error reading')).toBeNull();
    expect(logSeverity('2026-12-25 23:03:02 conexão com error no destino')).toBeNull();
  });

  it('logSeverity reconhece os níveis do java.util.logging em português', () => {
    const at = '28-Dec-2026 06:00:00.441';
    expect(logSeverity(`${at} INFORMAÇÕES [pool-25-thread-1] x`)).toBe('INFO');
    expect(logSeverity(`${at} ADVERTÊNCIA [pool-25-thread-1] x`)).toBe('WARN');
    expect(logSeverity(`${at} GRAVE [pool-25-thread-2] x`)).toBe('ERROR');
    expect(logSeverity('INFORMAÇÕES: Server startup')).toBe('INFO');
    expect(logSeverity('GRAVE: falha')).toBe('ERROR');
    // níveis de depuração não têm severidade, mesmo com outro nível no corpo
    expect(logSeverity(`${at} CONFIGURAÇÃO [x] ERROR y`)).toBeNull();
    expect(logSeverity(`${at} DETALHADO [x] ERROR y`)).toBeNull();
    expect(logSeverity(`${at} MAIS DETALHADO [x] ERROR y`)).toBeNull();
    expect(logSeverity(`${at} O MAIS DETALHADO [x] ERROR y`)).toBeNull();
    // no meio do texto é só uma palavra
    expect(logSeverity('paciente em estado GRAVE na UTI')).toBeNull();
    expect(logSeverity(`${at} INFO [x] estado GRAVE`)).toBe('INFO');
  });

  it('filterBySeverity separa os níveis em português e mantém o stack trace com o erro', () => {
    const info = '28-Dec-2026 06:00:00.408 INFO [w] a';
    const infoPt = '28-Dec-2026 06:00:00.441 INFORMAÇÕES [w] b';
    const warnPt = '28-Dec-2026 06:00:00.502 ADVERTÊNCIA [w] c';
    const errorPt = '28-Dec-2026 06:00:04.089 GRAVE [w] d';
    const trace = 'java.lang.RuntimeException: d';
    const all = [info, infoPt, warnPt, errorPt, trace];
    expect(filterBySeverity(all, new Set(['INFO']))).toEqual([info, infoPt]);
    expect(filterBySeverity(all, new Set(['WARN']))).toEqual([warnPt]);
    expect(filterBySeverity(all, new Set(['ERROR']))).toEqual([errorPt, trace]);
  });

  it('countBySeverity conta apenas cabeçalhos de entrada', () => {
    const sample = [
      '2026-12-18 10:00:00 INFO inicio',
      '2026-12-18 10:00:01 ERROR falhou',
      'java.lang.RuntimeException: boom',
      '\tat br.isgh.App.run(App.java:10)',
      '2026-12-18 10:00:02 WARN lento',
      '2026-12-18 10:00:03 DEBUG interno',
      '2026-12-18 10:00:04 SEVERE travou',
    ];
    expect(countBySeverity(sample)).toEqual({ ERROR: 2, WARN: 1, INFO: 1 });
  });

  it('compilePattern e highlightWithPattern reutilizam o padrão compilado', () => {
    expect(compilePattern('', false)).toBeNull();
    expect(compilePattern('(', true)).toBeNull();
    const p = compilePattern('a.b', false);
    expect(p).not.toBeNull();
    expect(highlightWithPattern('x A.B y', p)).toEqual([
      { text: 'x ', hit: false },
      { text: 'A.B', hit: true },
      { text: ' y', hit: false },
    ]);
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
