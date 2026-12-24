package org.sagacity.sqltoy;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.dialect.QueryExecutorBuilder;
import org.sagacity.sqltoy.dialect.utils.DialectUtils;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils;

public class ReviewRound3ScratchTest {
	@Test
	public void diag() throws Exception {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
		String raw = "select dateadd(week, 1+0, create_time) from t where id=?";
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(raw, "mysql", SqlType.search);
		System.out.println("DIAG sourceSql after parse = " + config.getSourceSql());
		System.out.println("DIAG config sql = " + config.getSql("mysql"));
		DBProfile profile = new DBProfile("jdbc:kingbase8://probe", "kingbase", DataSourceUtils.DBType.KINGBASE,
				"KingbaseES", 9, null, null, false).asEffective(DataSourceUtils.DBType.MYSQL, "mysql");
		System.out.println("DIAG profile isKingbase = " + profile.isKingbase() + " dialect=" + profile.getDialect()
				+ " realDialect=" + profile.getRealDialect() + " realDBType=" + profile.getRealDBType());
		SqlToyThreadDataHolder.setDBProfile(profile);
		try {
			System.out.println("DIAG holder isKingbase = " + SqlToyThreadDataHolder.getDBProfile().isKingbase());
			System.out.println("DIAG FunctionUtils quoted = " + FunctionUtils.getDialectSql(raw, "mysql"));
			System.out.println("DIAG config getSql with profile = " + config.getSql("mysql"));
			System.out.println("DIAG config dialect=" + config.getDialect() + " sourceSql=" + config.getSourceSql());
			QueryExecutor query = new QueryExecutor(raw).values(1);
			SqlToyContext context = new SqlToyContext();
			QueryExecutorBuilder.initQueryExecutor(context, query.getInnerModel(), config, true);
			SqlToyConfig unified = DialectUtils.getUnifyParamsNamedConfig(context, config, query, profile, true);
			System.out.println("DIAG unified == config " + (unified == config));
			System.out.println("DIAG unified sourceSql = " + unified.getSourceSql());
			System.out.println("DIAG unified dialect = " + unified.getDialect());
			System.out.println("DIAG unified sql = " + unified.getSql("mysql"));
			System.out.println("DIAG unified ctx sql = " + unified.getSql("mysql@kingbase"));
		} finally {
			SqlToyThreadDataHolder.clearDBProfile();
		}
	}
}
