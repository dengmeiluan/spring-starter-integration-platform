-- 故意损坏的语句：H2/MySQL 均无法解析（真实 DataSource 下必失败）；
-- runner 单测用 mock JdbcTemplate 对任何 execute 都抛错，内容无关紧要
THIS IS NOT VALID SQL;
