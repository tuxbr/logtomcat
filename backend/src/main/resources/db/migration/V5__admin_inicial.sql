alter table app_user add column initial_admin boolean not null default false;
update app_user set initial_admin = true where id = (select min(u.id) from app_user u
  join user_profile up on up.user_id = u.id join profile p on p.id = up.profile_id where p.system_profile = true);
