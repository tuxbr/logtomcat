create table changelog_publication (
    release_id integer primary key,
    published_on date not null
);
-- anteriores a este registro: mantem a data ja exibida
insert into changelog_publication (release_id, published_on) values (1, date '2026-12-24'), (2, date '2026-12-25');
