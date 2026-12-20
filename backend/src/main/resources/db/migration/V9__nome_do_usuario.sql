-- Nome da pessoa, obrigatorio. Quem ja existe comeca com o proprio username.
alter table app_user add column full_name varchar(150);
update app_user set full_name = username;
alter table app_user alter column full_name set not null;
