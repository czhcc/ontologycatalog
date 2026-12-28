-- Run once against an isolated H2 business database, separate from the configuration store.
create schema SALES;
-- Metadata must not expose this table to REPORTER.
create table SALES.INTERNAL (SECRET integer primary key);
create table SALES.REGIONS (ID integer primary key, NAME varchar(40) not null);
create table SALES.ORDERS (ID integer primary key, REGION_ID integer references SALES.REGIONS(ID), AMOUNT decimal(10,2));
insert into SALES.REGIONS values(1,'华南'),(2,'华东');
insert into SALES.ORDERS values(101,1,258.50),(102,1,125),(103,2,360);
comment on table SALES.ORDERS is '销售订单';
comment on column SALES.ORDERS.AMOUNT is '订单金额';
create user REPORTER password 'demo-read';
grant select on SALES.ORDERS to REPORTER;
grant select on SALES.REGIONS to REPORTER;
