create table oc_role(name varchar(32) primary key, level_no int not null);
insert into oc_role values ('ADMIN',5),('DOMAIN_MANAGER',4),('CURATOR',3),('EDITOR',2),('VIEWER',1),('AGENT',2);
create table oc_user(
 username varchar(80) primary key, display_name varchar(128) not null,
 secret varchar(255) not null, enabled boolean not null, epoch bigint not null default 1,
 last_login timestamp with time zone, created_at timestamp with time zone default current_timestamp);
create table oc_user_role(username varchar(80) primary key references oc_user, role_name varchar(32) not null references oc_role);
