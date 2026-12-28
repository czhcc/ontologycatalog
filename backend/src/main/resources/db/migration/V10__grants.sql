create table oc_domain_grant(username varchar(80) references oc_user,domain_id uuid references uc_domains on delete cascade,level_no int not null check (level_no between 1 and 4),primary key(username,domain_id));
create table oc_asset_grant(username varchar(80) references oc_user,asset varchar(256),primary key(username,asset));
create table oc_tool_grant(username varchar(80) references oc_user,tool varchar(100),primary key(username,tool));
