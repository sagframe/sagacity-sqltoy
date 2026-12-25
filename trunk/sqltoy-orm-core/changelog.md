# v5.6.104.jre8 2026-12-25
1、core同步上游6.0.22之后的日期时区批次(提交d9fd88b3a..1e7fbfbfe):①**java.sql墙钟口径统一**——java.sql.Date/Time/Timestamp作为JVM默认时区渲染的墙钟容器,DateUtil的convertDateObject/asLocal*/getSqlDate/getTimestamp/asSqlDate/asTime统一墙钟语义;BeanUtil/SqlUtil/SqlUtilsExt/XMLUtil/ParamFilterProcessor的java.sql与util.Date互转改为先按SqlToyConstants.getZoneId()取Local*墙钟再valueOf编码;②**1901年前时间戳偏移回归修复**——瞬时与墙钟字段互转统一走遗留日历(GregorianCalendar)模型(JDBC驱动/java.sql取值/SimpleDateFormat对时区首个转换点之前按raw offset解释,Asia/Shanghai在1901-01-01前为+08:00,而java.time按地方平时LMT+08:05:43,两套规则混用使1901年前墙钟偏5分43秒),DateUtil新增线程内缓存日历辅助,asDate(LocalDate/LocalTime/LocalDateTime)/asLocalDate/asLocalTime/asLocalDateTime瞬时分支/between/getWeekOfYear及ParamFilterProcessor周首周末/IdUtil改走该模型,1901年后与java.time逐毫秒一致;③format2China/getSqlDate/getTimestamp输出端时区修复(按getZoneId取字段,不再用JVM默认时区valueOf);④SqlToyConstants时区缓存;⑤**Kingbase-as-MySQL特判回退(与上游一致)**——移除DBProfile.isKingbase/IFunction.isKingbaseMysql及DateDiff/Extract/AddMonths/DateAdd单位加引号、DateTrunc原生trunc单绑定、SqlToyConfig@kingbase重适配、SqlScriptLoader@kingbase缓存隔离,KingbaseMysqlModeRealDbSmokeTest与6.0逐字节一致;⑥date-diff简洁策略——QueryExecutor.dateDiff(target,first,second[,unit])/ParamsFilter.dateDiff fluent,combineFilters映射asName→param,SqlToyConfig.getFullParamNames与QueryExecutorBuilder.wrapFullParamNames并入date_diff源params+目标param;⑦测试:新增SqlToyConstantsZoneIdCacheTest/DateUtilLegacyCalendarModelTest/OracleNclobMigrationBoundaryTest/XMLUtilConvertTypeTest,扩充ParamFilterUtilsRegressionTest/DmLobUpdateRealDbTest/CrossDbDialectFixTest/TranslateServiceCheckTimeArgTest(含B1同名重载fail-fast)/MysqlRealDbSmokeTest(补assumeTrue守卫),ReviewRound2ProbeTest保留既有substr混合?探针(遗留项)
2、jre8适配(登记于docs/sync-6.0-to-5.6.jre8.md):SqlToyConfig/BeanUtil的switch表达式(JDK14)改if-else链、BeanUtil的Constructor.canAccess(JDK9)改isAccessible/模式匹配instanceof(JDK16)改传统cast、DateUtil/DialectUtils的Matcher.appendReplacement用StringBuffer、SqlUtil的String.repeat(JDK11)改循环填充;BeanUtil的record支持(JDK16+)jre8不支持属合理缺省;中文提示本地化保留;其余main文件与6.0逐字节一致
3、门禁:JDK8真机core全量3733例0失败1错误(唯一错误为既有ReviewRound2ProbeTest.substrMixedBothStillFails探针,与6.0基线一致)25跳过;Docker真库验证(19库容器)MySQL/Oracle/PG/DM/MSSQL/DB2/HANA/ClickHouse/TiDB/StarRocks/Doris/openGauss/Highgo等日期时区用例全绿;Kingbase功能代码与测试均与6.0一致,kingbase-mysql-probe按6.0默认不配置(该测试跳过);vastbase因license无法启动其用例计入跳过
4、版本对应关系:本版=6.0.22+上游其后日期时区批次(d9fd88b3a..1e7fbfbfe);逐文件审计34文件25逐字节一致、7仅jre8适配差异、0遗漏,迟到提交1e7fbfbfe已补同步

# v5.6.103.jre8 2026-12-24
1、core同步上游6.0.22(2026-12-21~12-24,上游提交156d10dcb..c2c06eb25即6.0.22 tag,其上9ad602042仅发布说明):①extract/date_part补EPOCH分量(跨库耗时秒数)——按"两时间相减折秒"统一改写,覆盖达梦/Oracle(含OceanBase Oracle模式)/MySQL系/TiDB/Doris/StarRocks/SQLServer/H2/SQLite/DB2/ClickHouse/HANA等,DB2用BIGINT防2038溢出;pg内核系(含og族/kingbase/vastbase/瀚高/OSCAR)原生保留且裸字符串字面量补::timestamp定型;兼容from(紧凑写法与多行参数,二次转换幂等;②KingbaseES V9 MySQL兼容模式函数适配增强——mysql/mysql57的date_add/date_sub/add_months动态区间改TIMESTAMPADD、datediff年月分量改EXTRACT+CAST、周差改DIV、date_trunc季/周改跨兼容形态、to_date的ISO格式改CAST、year(timestamp)改EXTRACT(YEAR FROM ...)、uuid外来拼写改CAST(SYS_GUID() AS VARCHAR2(32));③负起点substr修复——MySQL系负起点字面量转char_length+RIGHT/CASE守卫(规避Kingbase mysql模式按PG语义返回整串),PG系/SQLServer/H2统一单绑定(含位置?实参经values/select派生表单次求值),SQLServer两参改常量长度substring(s,n,2147483647)(消除?复制),DB2含位置?原生透传;④Oracle/DM文本及二进制LOB修复——VARCHAR/OTHER+nativeType=LONGTEXT/TEXT/CLOB/NCLOB/LONGBLOB等映射按目标CLOB/NCLOB/BLOB绑定(新增NativeTypeUtils LOB族判定与DialectUtils.resolveOracleLobBindTypes,覆盖Oracle IDENTITY/SEQUENCE的save/saveAll/update/updateAll/saveOrUpdate全路径),DM/Oracle弹性更新与merge cast用cast(? as CLOB)/to_nclob(?),DDL按目标库输出CLOB/TEXT/NCLOB/BLOB/BYTEA/STRING等(MySQL保留LOB精度并剔除非法长度修饰);⑤openGauss系(OPENGAUSS/GAUSSDB/MOGDB/STARDB)boolean弹性更新改cast(? as boolean)定型;⑥TranslateFactory检测service回调第一参支持LocalDate/LocalDateTime(存量Date/Timestamp行为不变);⑦测试:新增ExtractEpochDialectTest/FunctionMatrixInvariantTest/TextLobMergeCastTest/BinaryLobMergeCastTest/OpenGaussBooleanUpdateTest/OracleLobUpdateRealDbTest/OracleIdentityLobSaveTest/DmLobUpdateRealDbTest/SqlServerSubstrTwoArgRealDbTest/KingbaseMysqlModeRealDbSmokeTest/TranslateServiceCheckTimeArgTest等,更新FunctionConvertMatrixTest/FunctionDialectFullMatrixTest/CommonFuncDialectTest/FunctionDefectRegressionTest等;全量函数适配矩阵(60模板x26方言)不变量门禁进入
2、补回第十六轮遗漏:上游6.0.21条目9的core依赖升级 httpclient5 5.6.6→5.7、HANA ngdbc 2.30.12→2.31.8(第十六轮误记"pom无上游依赖变更";已核验jre8兼容:httpclient5 5.7全626类major 52,ngdbc 2.31.8基础594类major 52);上游spring-framework 7.1.1/spring-boot 4.2.1等Boot2不适用项仍不跟进;审计确认6.0.21关键缺陷主代码均已同步(309日志中译英/IoTDB测试按登记不跟进)
3、jre8适配(登记于docs/sync-6.0-to-5.6.jre8.md):①SqlServerSubstrTwoArgRealDbTest的List.of→Arrays.asList、TextLobMergeCastTest的String.repeat→repeatText循环拼接;②MysqlRealDbSmokeTest两个新增真库用例补assumeTrue(available)守卫(上游缺守卫,无mysql-probe.properties时NPE);③DialectUtils/PostgreSqlDialectUtils三方合并保留既定适配(StringBuffer appendReplacement/文本块转拼接/中文消息);其余main文件与6.0.22逐字节一致
4、门禁:JDK8真机(E:\jdk1.8,1.8.0_513)core clean全量3637例0失败0错误(188例环境性跳过,类数458→469;较上轮+59例为新增11个测试类及既有测试类增补,跳过数因target无真库探针配置);starter 29例全绿(2例Spring版本守卫跳过)、solon 8例全绿、spring模块编译安装通过
5、Docker真库验证与Kingbase MySQL兼容小范围修正:①真库验证(16库容器,核心变更全覆盖):Oracle LOB 25+Identity LOB 5、DM LOB 12、SQLServer substr 2、openGauss 8、PG/openGauss/DB2 LOB merge 5、Extract EPOCH 11、FunctionFix 14等及MySQL/PG/DB2/SQLServer/Oracle/ClickHouse/HANA/HighGo/Kingbase(Oracle模式)/TiDB/Doris/StarRocks冒烟/定向套件全绿;②发现并修正 `dialect=mysql`+KingbaseES V9(V009R001C001B0025)MySQL兼容模式(通过线程DBProfile真实库类型识别,MySQL/TiDB/StarRocks回归不变):`DateTrunc` `DATE(x)`→`CAST(x AS DATE)`(已CAST/DATE字面量/括号不重复CAST);`Extract`/`AddMonths`/`DateAdd`/`DateDiff` 的 `timestampdiff`/`TIMESTAMPADD` 单位在Kingbase下加单引号(MySQL/TiDB/StarRocks保持裸关键字);`SqlToyConfig`静态XML运行期按sourceSql重适配并 `@kingbase` 缓存隔离、`SqlScriptLoader`代码SQL/include缓存隔离、`DateAdd`仅H2保留引号单位透传;源写法已带单引号(`dateadd('week',...)`/`datediff('hour',...)`/`INTERVAL '1' DAY`)不重复加引号,MySQL 9.7/TiDB 7.5.1/StarRocks实测生成SQL执行一致;③补充 Kingbase 引号单位/不重复CAST回归与静态SQL重适配回归测试(KingbaseMysqlModeRealDbSmokeTest 7例、CommonFuncDialectTest 24例、MysqlRealDbSmokeTest 7例、StarRocksRealDbSmokeTest 3例、ExtractEpochDialectTest 11例、FunctionConvertMatrix/FunctionDialectFullMatrix/FunctionDefectRegression/FunctionMatrixInvariant 共70例全绿)
6、当日收尾补充(2026-12-24下午,参数值预处理增强与位置?占位符修复):①DateTrunc位置?守卫回归修复——新加的"产物?数≠源码即IGNORE"笼统守卫误伤H2周截断(组合形态两次引用base→IGNORE退回原生date_trunc('week')的JDK相关周锚点,IncludeCountSourceRegressionTest count 3→0),base含位置?改单行values标量子查询单绑定(同SubStr口径,列/字面量内联形态不变),Kingbase mysql模式quarter/week含?改原生trunc(CAST(? AS DATE),'Q'/'IW')单次引用;②to-date filter补季度关键字first_of_quarter/last_of_quarter(DateUtil新增firstDayOfQuarter/lastDayOfQuarter,四季度边界/首末日幂等/null安全),别名first_quarter_day/first_day_of_quarter/last_quarter_day/last_day_of_quarter归一;default filter(parseDateStr)同步补季度关键字;③周关键字时区对齐——to-date与parseDateStr的first_of_week/last_of_week由ZoneId.systemDefault()改用SqlToyConstants.getZoneId()(sqltoy.default_zone),与DateUtil等全局口径一致;④新增<date-diff> filter——Java侧算params[1]-params[0]带符号差值写入单一目标参数(param),替代datediff(?,?)双占位符(默认自然天;DAYS自然天/HOURS/MINUTES/SECONDS/MILLISECONDS完整时刻/MONTHS/YEARS按日历分量差与DateDiff一致;源任一null/空白→目标null;参数个数≠2或源/目标参数未声明时响亮报错);新增DateUtil.between;SqlToyConfig.getFullParamNames并入date_diff的源params+目标param(否则装配阶段源值被丢弃,与clone同类坑,补单测);XSD新增<date-diff>元素、to-date format枚举补FIRST_OF_QUARTER/LAST_OF_QUARTER;⑤测试:ParamFilterUtilsRegressionTest补dateDiffBindsSingleSignedInt/dateDiffMonthsYearsUseCalendarComponentDiff/dateDiffSourceParamsMergedIntoFullParamNames/firstOfQuarterAndLastOfQuarter/defaultFilterQuarterKeywords,DateUtilNumberUtilFullCoverageTest补firstAndLastDayOfQuarter,CommonFuncDialectTest补positionalPlaceholderSafety/quotedUnit等;JDK8本机定向复跑:重点回归74例、函数包+计数/缓存隔离+DDL矩阵312例、utils+config.model+filter 1207例均全绿(全量门禁以最新HEAD复跑为准)

# v5.6.102.jre8 2026-12-19
1、同步上游6.0.21关键缺陷修复(部分同步;上游当日IoTDB新方言链路、依赖升级与晚间"日志中译英"批次不跟进,见docs/sync-6.0-to-5.6.jre8.md第十六轮):①updateByQuery直接set字段的JDBC类型错位修复【数据正确性】——恢复按目标字段类型传递paramsTypes(此前为兼容IN数组展开整体注释,导致CLOB等特殊类型只能按运行时值猜OTHER,Oracle 11g CLOB报ORA-01461);类型数组仅覆盖SET子句中最终存活参数前缀,null被replaceNull内联、空串在blankToNull=true下被转null而移除参数时其类型同步剔除;DialectFactory长度守卫改为"类型数组比最终参数值长才回退自动推断"(短前缀合法,SqlUtil.setParamsValue超出类型长度按OTHER);②ConcatWs位置占位符守卫——Oracle/DB2/SQLite/HANA/ClickHouse/IoTDB的NULL跳过拼接模板多次引用实参,位置占位符?被复制导致JDBC绑定错位;现按转换前后位置占位符数量守卫,数量变化即IGNORE保留原SQL,命名参数可安全重复展开不受影响;③FunctionUtils新增isTopLevelCastTo判定——日期转换器对已显式定型的实参不再二次套同型CAST(H2 DateDiff、Oracle/DB2/DM unix_timestamp等),IoTDB折叠相邻同型TIMESTAMP CAST(连带移植IoTDBDialectUtils);④ClickHouse主键为空保存拒绝【行为变更】——Dialect新增rejectEmptyPKOnSave()能力位(默认不拦),ClickHouseDialect开启,主键策略产号后主键仍为空即抛异常,不再静默写入NULL/0主键记录;saveOrUpdate空主键回退save重构为先解析分库目标再按实际方言判断(新增supportsSaveOrUpdate()能力位),TDengine声明无UPSERT语义;⑤TDengine单条save主键(主时间戳)为空自动填充当前时间【行为变更】——按主键字段类型Date/Timestamp/LocalDateTime填充,取系统时钟最高精度(毫秒库自动截断、微秒库可保留亚毫秒);批量saveAll不填充(同批多条同时间相互覆盖);⑥Mod取模%改写内联回Mod.java(sqlserver/IoTDB共用,输出逐字不变);⑦测试:新增SqlToyDaoSupportUpdateByQueryParamTypesTest/ConcatWsParameterSafetyTest/FunctionDuplicateCastRegressionTest(含实际解析路径)/ClickHouseSaveOrUpdateGuardRealDbTest/ClickHouseSaveOrUpdateFallbackRealDbTest/TDengineDialectSaveAutoFillTest,TDengineDialectContractTest/ClickHouseDialectTest等6个既有测试扩充IOTDB分支用例
2、jre8适配(登记于docs/sync-6.0-to-5.6.jre8.md,本轮新增):①IoTDBDialect/IoTDBDialectUtils随同步拷入(纯框架代码无驱动依赖)——使15个函数转换器与DataSourceUtils常量+URL探针/SqlToyContext/DBTransUtils/ReservedWordsUtil/SqlUtilsExt/PageOptimizeUtils/DefaultDialectUtils等共享文件与上游逐字节一致;core pom不引入iotdb-jdbc,无驱动时IoTDB方言不可达,IOTDB分支为不可达代码(函数转换器的IOTDB SQL文本分支经单测覆盖,不涉数据库);IoTDB真库/单元测试7个与docker探针不拷入;②B类三方合并4个(不变量校验通过):FunctionUtils(Set.of→HashSet、pattern-instanceof→cast)、FindInSet(switch表达式→if-else)、DialectUtils(appendReplacement改StringBuffer;另按60ff补getDeclaredField/currentTimeForFieldType,后者取309微秒精度方法体+中文javadoc)、SqlUtil(BLANK.repeat循环填充);③上游309c0acd2"日志中译英"批次不跟进,本线保持中文消息——DialectFactory/TDengineDialect取60ff(60ff00b41)blob形态,涉消息断言的测试取中文形态版本(MacroIfLogicTest/SqlResourceScannerRootAndDuplicateTest的309版不拷);④ConcatWsParameterSafetyTest/FunctionDuplicateCastRegressionTest的List.of→Arrays.asList;⑤版本对应关系:本版=6.0.20全量+6.0.21关键缺陷部分同步(上游IoTDB方言链路的真库验证、iotdb-jdbc依赖、日志中译英未随同步)
3、门禁:JDK8真机(E:\jdk1.8,1.8.0_501)core全量458类3578例,2例失败均为EpochOverflowFixRegressionTest的"引擎基线缺陷真实性"探针(对在线DM/mssql容器断言原生SQL报错,容器版本演进后不再报错——2026-12-19上午6.0分支6.0.21+JDK25同容器同2例同错,属环境漂移既有项非本线回归;第十五轮全绿系当日DM/mssql容器不可达、相关断言按假设跳过);122例环境性跳过(较上轮141减少19,系DM/mssql/CH真库用例随容器可达性从跳过转为执行);starter/solon/spring验证随本轮模块门禁

# v5.6.101.jre8 2026-12-18
1、core全量同步6.0.20(基线6.0.20正式发版tag;上游6.0.14的src与6.0.13发版内容一致,故本版一次性覆盖6.0.14→6.0.20全部变更):①processSql结构缓存(6.0.18引入,ProcessSqlPresence/ProcessSqlStructureCache)——裁剪/参数提取结果按"展开后SQL+presence签名+方言+反斜杠转义口径"缓存,命中后按活值重绑,静态SQL解析约7.0µs→0.06µs;含:ids[0]等下标命名参数的SQL整句不入缓存,SqlToyContext.destroy()不再清空JVM级共享结构缓存;②自定义count SQL统一走方言函数适配——configureCountSql统一count解析链(挂载前按方言清注释+函数适配),count保留展开后源码(sourceCountSql),跨方言重解析/realDialectFirst变体/CrossDbAdapter redo一律从源码出发;@include(含动态@include(:countFilter))自定义count同样保留展开源码;位置参数count与主查询参数次序统一(先按源码?顺序编号再做函数适配,修复datediff/timestampdiff等交换实参函数在count上绑定相反静默得错值);分页count缓存键改类型+长度前缀编码(修复不同参数值哈希碰撞串扰),generateOptimizeKey纳入调用级extend.countSql,调用级自定义count经clone隔离;③方言缓存隔离与源码保留——代码SQL缓存键补齐方言/sqlType/空白策略/全文四要素(修复sqlite解析后postgresql请求拿到strftime产物等跨方言错配),setSql/setCountSql失效对应缓存,@include取源码展开幂等;④QueryExecutorBuilder.checkCountSqlConflict与XML位置参数分页先编号再按执行方言适配(preparePositionalPageSql/namePagingCountParams);⑤函数适配收口——Instr位置参数残留修复、@if编码字面量算术误判收口(MacroIfLogic复合括号求值/字面量语境回落,字面量语境之外仍fail-fast)、appendReplacement/字符串处理健壮性;⑥debug sql ANSI语法高亮(新增sqlHighlight配置与SqlHighlighter SPI、AnsiSqlHighlighter方言感知实现,NO_COLOR环境变量约定);⑦分布式id计数key命名空间(distributeIdKeyNamespace配置,多应用/多库共用redis隔离同名表计数器),spring/starter的SpringRedisIdGenerator复用计数器模板(不再每次generateId都new RedisAtomicLong/RedisTemplate,key/value序列化口径与RedisAtomicLong一致保证兼容旧key);⑧新增ignoreEntitySchema(忽略实体上配置的schema,切库部署统一依赖连接默认schema)与translateFetchFailPolicy(翻译缓存拉取失败策略fail-fast/warn)配置;⑨scanResources单文件形态与资源名还原修复(与core SqlResourceScanner同口径:配置成具体文件时原样使用;jar entry名按"!/"切分+按资源存在性逐级还原,file路径整体URI解码);⑩JsonProvider实例化改经BeanUtil.loadClass多加载器解析(优先TCCL,适配应用类在子加载器的环境);⑪HttpClientUtils的rest翻译提交在4xx/5xx即使body为空也必须失败(否则REST翻译缓存把500/503空body当"成功但无数据",绕过translateFetchFailPolicy=fail-fast);⑫FileUtil按URL开流(getFile()是百分号编码的URL路径不是文件系统路径,含空格/中文/[#]名喂FileInputStream必然失败)与classpath资源URI解析失败warn+URL path解码回退;⑬StringUtil.clearSymMarkContent单遍扫描重写(消除每删一段从头indexOf+全串重新配对的O(n²));⑭solon/starter同步上述新配置装配;starter并行查询线程池awaitTerminationSeconds默认30(原-1不等待)、solon自建池有界等待超时后强制shutdownNow(避免非守护线程拖住JVM退出)
2、jre8适配(登记于docs/sync-6.0-to-5.6.jre8.md,本轮新增):①SqlConfigParseUtils.FastSqlParts由record改普通不可变类(保留组件方法名);②SqlToyConfig/FindInSet的switch表达式(JDK14)改if-else链;③FunctionUtils的Set.of改HashSet、pattern-instanceof改传统cast;④AnsiSqlHighlighter的Map.of改HashMap;⑤SqlUtil的BLANK.repeat(JDK11)改循环填充;⑥FileUtil/stream等JDK9+写法(List.of/Set.of/Map.of/文本块/.formatted/.repeat/stream.toList/readAllBytes/Path.of/try-with-resources直接引用变量)按既定转换规则落地;⑦文件级不拷:RELEASE-6.0.16/17.md、solon与starter的AOT套件(SqltoyRuntimeNativeRegistrar族/SqltoyBeanFactoryInitializationAotProcessor/SqltoyAotHintsTest/aot fixtures与aot-nested资源/aot.factories)、SqlToyContextBuilderScanResourcesTest(本线solon builder无AOT扫描分支,starter侧scanResources单文件修复属JVM路径照常移植并配套测试);⑧starter/solon的AutoConfiguration/Builder合并中AOT专有分支(构建期资源清单烤制readNativeResourceList/mergeNativeEntityClasses/NATIVE_*常量)按基线不移植,新增的JVM属性装配(ignoreEntitySchema/translateFetchFailPolicy/sqlHighlight/distributeIdKeyNamespace)全部进入;⑨测试适配:SwallowCatchCloseoutTest的NPE消息断言按运行JDK分派(helpful null消息为JDK14+特性,JDK8下getMessage()为null);DialectCacheIsolationTest的"CTE+@fast位置参数"用例按H2版本守卫跳过(H2 2.2.224引擎限制:CTE经派生表包装后体内?参数绑定恒0行,原生JDBC可复现,非框架缺陷);starter SqltoyAutoConfigurationResourceNameTest的jar目录枚举2用例按Spring版本守卫跳过(Spring 5.3 UrlResource对含空格/?/#/%的entry名与存放路径无法构造相对URL,Spring 6.1修复);SpringRedisIdGeneratorRedisTest经ClientOptions钉RESP2(jedis-mock不支持RESP3,Lettuce 6.x不自动回落)
3、pom:保持jdk8兼容线基线,随上游升级——mongo 5.17.0、jackson2 2.23.1、postgresql 42.7.15、sqlite 3.55.0.0、hana 2.30.12、httpclient5 5.6.6;sqlserver由12.8.1.jre8纠正为13.6.3.jre8(与上游13.6.3.jre11同版本族的jre8变体;12.8.1.jre8于镜像不可用且本地仓库缺失);vastbase保持2.16.1v(同步上游2026-12-03注记:2.17.1p起内嵌shaded org.postgresql类集会遮蔽postgresql驱动);starter补mongo driver-core/bson整套同版本锚定(bson-record-codec为JDK16+不引入)与jedis-mock/lettuce-core/spring-data-keyvalue测试依赖;上游spring-framework 7/spring-boot 4.2/solon 4.2/junit6不跟进(本线为Boot2/javax生态基线)
4、测试体系:core全量451类3528例全绿(141例环境性跳过,含本轮新增H2版本守卫1例;较v5.6.99.jre8基线371类2887例/82跳过大幅扩充——上游6.0.14→6.0.20新增全部测试随同步进入,环境性跳过增加主要为真库冒烟与驱动探测类);starter 29例全绿(2例Spring版本守卫跳过)、solon 8例全绿(新增SolonTaskExecutorTest)、spring模块编译通过
5、版本对应关系:本版本(v5.6.101.jre8)内容等同上游**6.0.20**(6.0.20 tag a0be7102f,其上仅发布公告文档提交;6.0.19为quarkus扩展发版号,核心无对应变更)

# v5.6.100.jre8 2026-11-24
1、solon插件@Db支持注入SqlToyDao(上游PR!47):DbManager新增按数据源缓存的getSqlToyDao(切换上下文时随其余缓存一并清空),SqlToyDbInjector补齐SqlToyDao注入分支(此前仅支持SqlToyLazyDao/LightDao/SqlToyCRUDService);core无变更,JDK8上solon模块7例全绿
2、补齐spring-boot-starter的SqlToyDao存量缺口(本侧独有,上游一直有而5.6线漏移):starter此前只装配sqlToyLazyDao/lightDao/sqlToyCRUDService三个bean,Boot2用户无法直接@Autowired SqlToyDao;现补入starter自己的org.sagacity.sqltoy.dao.impl.SqlToyDaoImpl(与spring模块同款实现,含updateFetch入口)与sqlToyDao bean(@ConditionalOnMissingBean,与相邻bean同风格);JDK8上starter编译与4例测试通过

# v5.6.99.jre8 2026-11-24
1、core全量同步6.0.12(基线至6.0.12正式发版):6.0.12的全部修复与新特性整体进入——①数组参数全链路:Object[]与原始类型数组(int[]/long[]/char[]等)和Collection同路径定型绑定(定型数组直接取组件类型,空数组/全null元素亦可绑定{};此前Object[]与原始数组直落setObject,pg内核系驱动报malformed array literal),setArray的createArrayOf类型名统一小写pg规范名并纳入kingbase/pg系/Double[]/Boolean[]/Short[],ResultSet回写(resultUpdate)同口径归一,日志拟合(SqlExecuteStat.fitSqlParams)对标量比较符位置的数组/集合参数按方言分派输出(pg内核系/H2为ARRAY[..]、clickhouse为[..]、无原生数组语义的方言输出各库二进制字面量揭示形态并附array注释,消除"日志单元素数组='a'可查出而程序报错"的假阳性),BeanUtil.convertType的List/Set分支由instanceof Object[]放宽为isArray+convertArray装箱归一;②nativeType特殊类型族机制:新增NativeTypeUtils,解析期将@Column(nativeType)归一为json/jsonb/bson/vector/geometry/array/uuid逻辑族(FieldMeta/ColumnMeta新增specialFamily与arrayComponentType),merge into的using-select cast与DDL生成按目标方言翻译族形态(修复quickvo按开发库生成nativeType、部署到其他库时原样消费产生非法cast/非法DDL),type未显式声明(OTHER)时按族上调jdbcType,uuid族列按方言承载(原生uuid/uniqueidentifier/varchar(36));③新增单实体对象化updateFetch:LightDao/SqlToyDao/SqlToyLazyDao的updateFetch(entity,callback,uniqueProps...)按唯一属性锁查询后修改、只更新不插入(记录不存在返回null;定位值为空同样视为不存在,不按is null命中无关行),Dialect新增9参updateSaveFetch默认方法(insertIfAbsent=true时回落8参重载,第三方对方言的既有覆写继续生效);④lambda编程式缓存翻译:LambdaQuery.translates(Translate...)/translate(cacheName,key,target)/同列translate(cacheName,column),单表通道透传EntityQuery.translates自动补充"key as column"查询列,join/SQL通道按结果列别名原地翻译(link.Query新增translates入口,getValue同口径携带),count不携带翻译,findColumns/聚合终端/union分支/CTE与@fast内层/未投影列/distinct与groupBy补列冲突等边界快速失败;⑤跨库DDL与绑定修正:H2的TIMESTAMP WITH TIME ZONE建表保留时区、geometry族外部拼写按目标归一(DM收敛为ST_GEOMETRY)、tinyint/longvarchar类型按方言分派(pg内核系与db2为SMALLINT、CLOB族)、sqlserver默认NVARCHAR且超4000转NVARCHAR(MAX)、hana保留原生TINYINT、doris/starrocks的BLOB承载、SQLServer的VECTOR仅2025+支持不再自动降级、vastbase/hana的boolean写入与update/merge的cast、UUID读回统一为String/32位无连字符UUID绑定自动归一/SQLServer uniqueidentifier规范绑定、DB2的OffsetDateTime/ZonedDateTime绑定修正;⑥sqltoy.xsd的like过滤元素说明勘误;配套quickvo-maven-plugin升级至2.0.7;6.0.12自身无依赖变更,本版pom依赖与v5.6.98.jre8一致
2、jre8适配与已知边界(登记于docs/sync-6.0-to-5.6.jre8.md):①Oracle TIMESTAMPTZ读回归一在ojdbc8 19.24(JDK8可用的最后一条Oracle驱动线,本线pom基线)上不生效——该驱动的TIMESTAMPTZ只有offsetDateTimeValue(Connection),没有6.0侧ojdbc11 23.x的无参offsetDateTimeValue(),ResultUtils按驱动能力反射解析为null、保留驱动对象(即v5.6.98.jre8的行为),需要可读值时请在SQL端to_char或VO用Timestamp接收;②测试代码的List.of/Set.of(JDK9)转Arrays.asList/HashSet;③其余main变更文件与6.0.12逐字节一致,仅DialectUtils/PostgreSqlDialectUtils/BeanUtil三个已登记适配文件经三方合并进入(上游改动原样套用)
3、测试体系:6.0测试矩阵随6.0.12同步扩充至347类2714例全绿(82例环境性跳过;较v5.6.98.jre8实测基线330类2583例新增131例:17个新增测试类127例+DDLConvertTypeMatrixTest由7例扩至11例),与同步前提交逐类比对无类丢失、既有测试类计数零变化;新增UpdateFetchEntityH2Test/LambdaCacheTranslateH2Test/CrossDbDialectFixTest/SqlToArrayLogTest/UuidReadNormalizeTest/SqlUtilsExtArrayResultUpdateTest/SqlUtilUuidWriteBackTest/WrapSelectFieldsArrayCastTest/DDLArrayConvertTypeTest/EntityManagerNativeTypeUpliftTest/NativeTypeSpecialFamilyTest/BeanUtilArrayConvertTypeTest/WrapSelectFieldsGeometryTest/OracleTzNormalizeTest/DDLUuidFamilyTest/DDLBinaryByteArrayTest/SqlUtilUuidNullBindTest;spring/starter/solon三模块对本core编译+测试验证通过(starter 4例/solon 7例)
4、6.0.12发版后开发内容同步(2026-11-24):①树形与集合计算性能与健壮性批次——CollectionUtil.sortTreeList由O(n²)改为按pid分组+前序挂接的O(n)(新增公开方法appendTreeChildren,挂接顺序与原先一致),TreeDataSort的树排序复用该方法,getTopPids与逐层汇总的父节点查找改为"文本索引+宽松比较"(修复id为bigint而pid为int这类类型差异导致全部行被当作根节点、树形结构与逐层汇总实际不发生),逐层汇总先向前探测16行再按需建索引(汇总列正好是id列时不建索引,因id会在汇总过程中被改写),id/pid类型完全不相交或存在挂不到根的行时给出告警、无根节点给出带说明的异常;②数据旋转(pivot)单类别列按类别文本建索引(非常规取值类型仍逐个比对,行为不变),类别参照为空或首元素为null不再抛数组越界/空指针;③判重键撞键修复——ResultUtils.extractCategory与CollectionUtil.clearRepeat的判重键由"各列文本直接拼接"改为"逐列文本组成的列表"(原先(1,23)与(12,3)、或参数值本身含},{时会被误判为同一项而丢数据);④分组汇总的分组列比较改Objects.equals空安全(null与null同组,null与非null不同组);⑤innerArrayToList由remove+add改为set(消除逐行搬动的O(n²));⑥BeanUtil枚举转换按原始key文本记忆命中结果(ClassValue按枚举类归属+512上限,未命中仍走原逻辑)、getProperty/getComplexProperty缓存键去掉":get"前缀、ARRAY_PATTERN不含'['时提前返回;⑦MapperUtils的setter元数据按方法列表缓存(嵌套映射时每个父行不再重算);⑧SqlUtil的@fast标记正则预编译、StringUtil.splitRegex正则分支复用PATTERN_CACHE
5、测试体系:随本批新增13个测试类92例(另4个文件为差分参照实现与夹具,不作为测试执行),core全量360类2806例全绿(82例环境性跳过);与上批347类2714例逐类比对——无类丢失、既有测试类计数零变化;新增TreeDataSortDifferentialTest(14例)/TreeIdPidTypeToleranceTest(12例)/CollectionUtilPivotDifferentialTest(12例)/CollectionUtilTreeSortDifferentialTest(9例)/SqlUtilUniformFastMarksTest(7例)/CollectionUtilGroupSummaryDifferentialTest(6例)/ResultProcessorsH2Test(6例)/TreeDataSortRootCheckTest(5例)/BeanUtilEnumInstanceCacheTest(5例)/CollectionUtilNullGroupValueTest(5例)/StringUtilSplitRegexTest(5例)/CollectionUtilClearRepeatTest(4例)/BeanUtilPropertyCacheKeyTest(2例);spring/starter/solon三模块验证通过(starter 4例/solon 7例)
6、计算器与结果处理算法缺陷修复(2026-11-24晚)【①属产物可见的行为变更,升级需注意】:①环比/反转计算器的下标与边界修正——ColsChainRelative/RowsChainRelative/ReverseList的负数startRow/startColumn钳到0(原按负下标取值越界),负数endRow/endColumn改python式从末尾计(dataSize+end,-1即最后一行/列;原dataSize-1+end差1),ReverseList交换次数改(end-start+1)/2(原(end-start)/2在偶数长度时少交换最中间一对,2行时完全不反转),RowsChainRelative正/逆序循环边界改为含首组/末组(原groupSize=1时漏掉首行/末行;groupSize=2结果不变,groupSize>=3且首/末分组不完整时旧实现会取到区间外的行抛数组越界,新实现跳过该不完整分组);②MapperUtils——父类链遍历加null守卫(接口的getSuperclass()为null,原遍历到接口即NPE),值可赋值给字段类型(含子类/实现)时直接赋值(修复Map<-HashMap、Number<-Integer、Object<-String、raw List<-ArrayList等被静默丢弃或递归映射接口NPE);③ResultUtils——多列link键与一对多分组键由拼接文本改为逐列文本列表(值含下划线/逗号时不同组合会撞键,致link分组与一对多级联主对象分组错乱),排序比较改为按当前比较对动态判型(原仅由首值定类型后无条件强转,混合类型列抛ClassCastException)
7、测试体系:随本批新增4个测试类32例,core全量364类2838例全绿(82例环境性跳过);与上批360类2806例逐类比对——无类丢失、既有测试类计数零变化;新增CalculatorsH2Test(12例)/RealScenarioH2Test(9例)/MapperUtilsSubclassMappingTest(6例)/ResultUtilsCollectionTest(5例);spring/starter/solon三模块验证通过(starter 4例/solon 7例)
8、混合类型排序与日志口径收口(2026-11-24):①CollectionUtil.compareValue与ResultUtils.sortList同一口径——比较对两侧都符合dataType才走类型化比较,否则退回文本比较(长度优先),修复sortList/groupSort在同一列混有字符串与数字时的ClassCastException(同构列结果不变);②TreeDataSort的"id与pid类型完全不相交、所有行都被当作根节点"提示由warn降为debug(按条件过滤的树形查询如只查顶层本来就会全为根,属正常用法,避免大结果集持续刷日志);③RowsChainRelative循环边界注释补groupSize>=3的越界说明、MapperUtils的javadoc归位到reflectListToBean、ResultUtils的link键/分组键javadoc改为List形态描述(均无代码变化);新增CollectionUtilSortMixedTypeTest(4例),core全量365类2842例全绿(82例环境性跳过),与上批364类2838例逐类比对无类丢失、既有类计数零变化;spring/starter/solon三模块验证通过(starter 4例/solon 7例)
9、rows-chain-relative死循环与越界修复+独立复核套件(2026-11-24):①RowsChainRelative——起止行之间没有数据时(如start-row比end-row大1、负数end-row恰好超出末尾1行、start-row超出最后一行)提取不到分组值,groupSize为0会让循环步长为0从而死循环,现钳到1(与ColsChainRelative一致);relative-index超出分组长度时取到的行会落在起止行之外(原数组越界),改为跳过;②新增org.sagacity.sqltoy.recheck独立复核套件6个类43例(CacheAndRegexRecheckTest/CalculatorFixRecheckTest/MappingAndSortRecheckTest/PivotAndKeyRecheckTest/RowsChainRelativeH2RecheckTest/TreeAlgorithmRecheckTest),参考实现按优化前源码重新转写、不复用既有对拍基准类,覆盖缓存与正则、计算器边界、映射与排序、行转列与判重键、树形算法,以及死循环修复的真实链路(sql xml→H2查询→ResultUtils分发→RowsChainRelative);③jre8适配:CacheAndRegexRecheckTest的String.isBlank()(JDK11)转trim().isEmpty();core全量371类2885例全绿(82例环境性跳过),与上批365类2842例逐类比对无类丢失、既有类计数零变化;spring/starter/solon三模块验证通过(starter 4例/solon 7例);同批跟进(2026-11-24):RowsChainRelativeH2RecheckTest的对照用例改用默认乘数1、保留3位小数(期望值相应更新),并将context捕获为局部final变量供工作线程使用——纯测试调整,无产品代码变化,core全量仍371类2885例全绿
10、IS-A直赋的副本语义修正(2026-11-24):上批"值可赋值给字段类型即直接赋值"会让同类型嵌套DTO与源对象共用实例(原行为是递归映射产生独立副本),现修正为——①类型相同且字段类型有无参构造时仍走DTO->DTO递归映射,保持"映射结果不与源对象共用嵌套对象"的副本语义;②类型相同但字段类型没有无参构造(不可变对象、非静态内部类)时递归映射必然失败,改为直接赋值不丢弃;③递归映射不出结果(集合类、Locale等没有成对get/set属性的类)而值可赋给字段类型时也直接赋值(原先属性被静默丢弃);BeanUtil.cachedNoArgConstructor的javadoc同步说明其供MapperUtils判断能否递归产生副本。用例锁定:同类型嵌套DTO以assertNotSame断言独立副本、无无参构造类型直赋不丢弃,以及Node/不可变对象/内部类/raw ArrayList/HashSet/Locale/LinkedHashMap/StringBuffer等综合复核;core全量371类2887例全绿(82例环境性跳过),spring/starter/solon三模块验证通过(starter 4例/solon 7例)
11、越界配置可见化与映射热路径优化(2026-11-24):①rows-chain-relative的relative-index超出分组长度[0,groupSize)时对应行会被跳过(表现为少算值),属配置错误,现一次性warn告警使其可见(跳过行为不变);②MapperUtils把setter原始参数类型一并缓存进元数据(Class[] methodParamTypes),映射热路径直接读数组,消除每单元格多次getParameterTypes()的数组clone分配(两条映射路径同步),取值结果不变;core全量371类2887例全绿(82例环境性跳过),类数/例数与上批一致,spring/starter/solon三模块验证通过(starter 4例/solon 7例)
12、版本对应关系:本版本(v5.6.99.jre8)内容等同上游**6.0.13**——即6.0.12正式发版内容(第1~3条)加上其后全部开发内容(第4~11条,至上游提交ac90f3021),上游4个pom已升至6.0.13;第1~3条中"与6.0.12逐字节一致"等表述为各轮同步当时的基线记述,保留不改
13、JDK8真机门禁(2026-11-24):在真实JDK8(1.8.0_513)上clean全量371类2887例全绿(82例环境性跳过),与JDK17+--release 8的类数/例数完全一致;真机发现并适配1处JDK差异——DateUtilScenarioTest的中文月份/星期"短名"期望值按JDK9+的CLDR写死(8月/周二),而JDK8用传统JRE locale数据(八月/星期二),改为按运行JDK选择期望值(非框架缺陷,DateUtil只是按locale委托SimpleDateFormat;全名与英文/日文形态两代一致);另核对发布依赖字节码均为class 52及以下、四个pom的中央仓库元数据与source/javadoc/gpg/发布插件齐全

# v5.6.98.jre8 2026-11-19
1、core全量同步6.0.11(基线至6.0.11正式发版):6.0.11的全部修复与新特性整体进入——SQL解析反斜杠方言体系(CTE解析越界/函数参数切分按方言区分引号转义语义)、like过滤元素与LIKE转义统一(escape-mode raw/legacy、处理顺序"先转义值再拼appendStr最后补%")、hasOrderBy排序表达式括号误判修复(isTopLevelOrderBy相对深度复核)、健壮性收口批次(DATE/TIME/TIMESTAMP参数绑定NPE改响亮报错、fat-jar嵌套根URL双形态比对、BeanUtil Short/Byte解析归一)、主键生成器缓存多上下文隔离(EntityManager.IdGeneratorsInstance由static改实例)、insert静态sql缓存key补齐上下文/连接维度(pf+uf)、JVM级静态配置首占口径收口(functionConverts/keywordSign延迟到initialize经claimStaticState生效)、翻译缓存管理器去JVM共享(TranslateEhcacheManager/TranslateCaffeineManager的cacheManager由static改实例)、缓存更新检测器去重集合改解析会话局部、Solon DbManager全局门面加固(setContext切换清空缓存DAO并告警)、动态缓存管理器去JVM共享(FIFODynamicFetchCacheManager状态Map与检测调度器改实例级、按需延迟启动)、类级@Translate注解缓存改ClassValue、热部署按类名缓存收口(enumClassMap TCCL优先+装载器校验、MapperUtils改ClassValue)、BeanUtil/EnumUtil静态缓存统一改ClassValue(热部署类卸载泄漏收口)、JWT token缓存过期清理与容量上限、@virtualTable()兼容前置from写法
2、6.0.11发版日配套修复(2026-11-19):①SqlToyContext initialize失败回滚——新增claimedStaticStateKeys记录本context认领的JVM静态配置key,initialize抛异常时释放首占权(否则失败的context永久锁死functionConverts/keywordSign/dialectConfig等含注入正则在内的配置);②FIFODynamicFetchCacheManager清理顺序并发修复——clear/remove与过期检测统一"先删过期登记再清数据";③BeanUtil原生byte/short空串/null窄化修复——null段新增primitiveShortType特判、case25/case29空串返回(short)0/(byte)0(原Integer装箱0无法经Method.invoke窄化);④TranslateCaffeineManager.destroy补cacheNameSet.clear()(spring/starter双份,否则init重建后keepAlive/heap配置静默丢失);⑤solon targetPoolName三分支语义对齐spring——默认值"none"→null,未配置/空时建默认池、显式"none"不建池回落core的commonPool
3、LIKE转义顺序批次(2026-11-19晚):①processLike判定"值已含未转义%"由replace("\\%","")改为反斜杠奇偶扫描(修复right模式尾部\值前缀匹配退化为全模糊);②AbstractWhere的wrapLike/exactLike对齐"先转义值最后补%"同序(修复like/notLike/likeRight/likeExact*尾部\把补的%转义为字面量,单表与join双通道同获修复);③HttpClientUtils index拼接防重复(url已指向/idx/_search时pathPrefix已含index,endsWith守卫跳过);④loop宏边界修复——SqlLoop indexOf("#[")>0→>=0(首字符边界)+全空迭代跳过(孤立or/and非法sql)、@secure-loop skipBlank语义贯穿循环内引用集合
4、solon插件参数补齐(2026-11-16):新增SolonTaskExecutor(默认线程池包装,TTL上下文传播/关闭语义对齐spring ThreadPoolTaskExecutor)、Builder在targetPoolName未配置/空时按taskExecutor参数构建默认线程池(修复此前仅targetPoolName生效、threadNamePrefix/corePoolSize等8项参数配置无效)、PluginImpl.stop经类型识别关闭自建池、jsonProvider装配补null守卫;starter回移sqlInjectionRegexes属性绑定(6.0于2025-5-15增加而本侧漏移)
5、jre8适配(登记于docs/sync-6.0-to-5.6.jre8.md):records支持剥离、jackson3剔除、ES栈保留httpclient4+elasticsearch-rest-client、rest翻译/JWT通用http提交为httpclient5(FQN共存);语法转换——文本块→拼接(收尾定界符独占一行时末尾补\n)、repeat→nCopies、var→显式类型、Map.of/List.of→HashMap/Arrays.asList、readAllBytes→循环读取、FileWriter(File,Charset)→OutputStreamWriter、canAccess→isAccessible、appendReplacement(StringBuilder)→StringBuffer、getPlatformClassLoader→getSystemClassLoader().getParent();HttpClientUtilsUriTest异常类用hc4包名;LambdaCompositionH2Test链式CTE按H2版本守卫跳过
6、测试体系:6.0测试矩阵随6.0.11同步扩充至2541例全绿(330类)——新增SqlToyContextInitFailureRollbackTest/BeanUtilPrimitiveBlankAssignTest/LikeFilterChainParityTest/LambdaLikeBackslashH2Test/LoopDeepEdgeTest/SqlLoopBlankRefResidueTest/SuspectVerificationTest/SqlToyContextBuilderParityTest等;已知环境差异按守卫跳过(链式CTE/fat jar/真库冒烟);spring/starter/solon三模块编译+测试验证通过(starter 4例/solon 7例)

# v5.6.97.jre8 2026-11-13
1、core全量同步6.0(基线至6.0.10正式发版):首轮src/main 211个文件镜像(139修改+71新增+1重命名)+6.0.10发版波18个文件,此后5.6.jre8的core即为6.0的jre8编译目标,6.0的全部修复与新特性(lambda条件体系/JsonProvider SPI可插拔JSON/新函数转换器族/新方言highgo与GBase8s/嵌套jar实体扫描/jar物理URL资源加载/Ant路径匹配统一)整体进入,由移植的6.0测试矩阵直接背书;6.0.10发版前四批缺陷修复一并同步:①fat-jar空根classpath*:嵌套根已覆盖外层app.jar时java.class.path不再补外层根,同一SQL不再以nested/外层两种URL形态各命中一次(breakWhenSqlRepeat下重复sqlId阻断启动);②单参to_timestamp(列/占位符)在oracle/dm/OB原生透传不再误按PG epoch语义转换(数值字面量仍按epoch;DB2保留epoch转换),week/weekday/dayofweek族Oracle/DM/OB字面量日期入参包to_date定型规避ORA-01861、DB2字面量cast定型;③五个新转换器(unix_timestamp/from_unixtime/substring_index/truncate/week族)及DateTrunc/FindInSet的OCEANBASE方言归属统一为Oracle系(dialect=oceanbase即Oracle模式租户);④分页count缓存会话身份:schema/catalog每次从当前连接读取(同连接池setSchema切换多租户不再钉死首次会话致count串用)、账号读取失败不缓存、元数据读取catch Throwable(老驱动getSchema抛AbstractMethodError);⑤集合运算判定(SET_OPERATION_PATTERN与SqlUtil口径对齐)排除minus(a,b)等函数调用形态,修复ClickHouse的minus()算术函数被误判为集合运算致分页误包派生表(内层重复列名报Duplicate column name),count改写/top/random三条链路全覆盖;⑥并行分页count租户上下文——count的SQL准备(参数求值+租户/权限拦截器)移至调用线程,工作线程只做JDBC执行(普通ThreadLocal租户上下文在TTL executor也只传播TransmittableThreadLocal,修复前工作线程构建count SQL丢租户过滤且污染含租户key的缓存);⑦租户拦截器分页尾缀定位:无where的实体分页SQL租户条件插在limit/offset rows/fetch first之前,PAGE_TAIL_PATTERN尾边界改零宽前瞻(?=\W|$)且数字[0-9]+(SQL以"limit ?/limit 10"结尾无尾随空白的findTop形态不再拼错位置);⑧lambda组合共享成员栈式归还——成员同时被外层union与内层CTE共享引用时,内层渲染结束恢复外层已下发的dbType与递归标记;递归标记覆盖递归成员自身的CTE/@fast内层+同层重复成员身份去重;⑨StarRocks PRIMARY模型键列强制NOT NULL(真库实测仅PRIMARY报"primary key column cannot be nullable",Doris各模型可空保持原语义);⑩SqlXMLConfigParse嵌套jar资源流与扫描侧策略对齐(嵌套URL不再setUseCaches(false),避免流关闭连带关闭加载器共享的JarFile);⑪CollectionUtil.putBounded超限回收加CAS单飞门闩(并发突发不再各自回收1/4近乎清空,按水位循环回收至3/4),codeSqlCache/BeanUtil方法与映射计划/convertSqlMap统一受益
2、jre8适配(登记于docs/sync-6.0-to-5.6.jre8.md):records支持剥离(JDK16 API)、jackson3剔除(JDK17生态,JsonProvider保留fastjson2/jackson2双实现)、ES栈保留httpclient4+elasticsearch-rest-client(rest5-client为JDK17字节码)、rest翻译/JWT认证的通用http提交移植为httpclient5(与hc4经FQN共存)、10处JDK9+语法修正(文本块/repeat/isBlank/canAccess/appendReplacement-StringBuilder/var/toList/Map.of/readAllBytes/FileWriter-Charset)
3、pom依赖全部升到jdk1.8场景最新正式版:h2 2.2.224(2.1.214后最后jre8版)、ehcache 3.10.8、clickhouse-jdbc 0.10.0、sqlserver 12.8.1.jre8、ojdbc8 19.24.0.0、junit 5.11.4;httpclient5/jackson2/mongo/fastjson2/slf4j保持6.0版本(字节码验证均为class 52);clickhouse测试驱动补optional标记(对齐6.0.10)
4、测试体系:6.0测试矩阵整体移植并随6.0.10同步扩充至2370例全绿(299类)——补齐首轮遗漏的like转义方言30例与convertFieldsToCols边界12例、6.0侧8个独有测试(SqlConfigParseUtilsProcessSqlTest/FileUtilCopyFolderTest/StringUtilEdgeTest轻量jre8适配,SqlServerRealDbSmokeTest/LambdaFullCoverageH2Test/SortTablesTopologicalTest/EdgeBatch5Test/FileUtilMatchAntPathTest直接拷入)、6.0.10发版测试12例随修复同步引入;已知环境差异按守卫跳过——链式CTE参数绑定(H2≤2.2.224引擎限制,非框架缺陷)、fat jar集成测试(需JDK17生态boot-loader)、真库冒烟无环境时0例执行;spring/starter/solon三模块对新core API编译验证通过
5、废弃方法改进(全部行为等价,零API移除):①USF锁游标回读迁移至processResultRow新签名(ResultColumnMeta[]查询级一次构建,原废弃桥接签名逐行重建列元数据;自此废弃签名无框架内部调用方,仅保留第三方兼容);②废弃shim委派收口——TreeTableModel.rootId→pidValue、Update.forceUpdateProps→forceUpdateFields、SpringAppContext.setContext→setApplicationContext(spring与starter双份),单一赋值路径;③LightDao的update()链式javadoc示例改用forceUpdateFields(原示例引导用户调用废弃方法);④SqlToyLazyDao.cacheMatchKeys废弃签名补@see迁移指引;⑤核心435源文件经javac deprecation扫描零"uses or overrides a deprecated API"警告(框架内部不再调用任何废弃方法)
6、先行回移批次修复明细(2026-11-11按6.0对照逐项回移,后被全量同步整体覆盖并经6.0测试矩阵二次背书,以下7~19为明细):
7、事务与连接安全:executeSql/insertReturnPrimaryKey的autoCommit恢复移入finally、手动提交场景失败补回滚(与batchUpdateByJdbc范式对齐,异常路径连接不再带被改写的提交方式归还池);findByJdbcQuery setter阶段异常关闭已创建statement;Execute链接autoCommit默认值由false改为null(不强制提交语义)
8、线程安全与缓存:SqlScriptLoader的initialized/SQLRESOURCESDIRTOLIST标志volatile化、initialize/destroy方法synchronized;分页优化总数缓存键sqlId升级为sqlId@dialect(多数据源各方言count不串用);codeSqlCache超限改putBounded回收约1/4继续写入(原写满后永久停缓存);方法匹配缓存加10万上限;缓存键类名改Class对象身份(BeanUtil/MapperUtils,devtools/OSGi类重载场景旧缓存不自愈+类卸载回收,cascadeModels/dtoEntityMapperCache改ClassValue承载)
9、工具类缺陷:BeanUtil convertType千分位分组逗号剥离(number-format产物"8,888.0000"映射数值属性报错)、primitive long精确解析(原经Double中转雪花ID>2^53静默失真)、科学计数/小数归一、byte[]属性String绑定显式UTF-8;SqlUtil.processResultSet裸List路径补ext列预分类归一(oracle JSON/VECTOR列getObject抛ORA-17004);gaussdb系Long[]数组绑定INTEGER→BIGINT;DataSourceUtils生成键列大小写补齐pg折叠家族;loadAllMapping级联装配O(n*m)改索引分组O(n+m);多列link列元数据提出行循环
10、动态SQL解析:#[...]片段剔除后清理括号组内悬挂and/or连接符(如"and ( or t.b=:b )"残缺SQL);CTE物化hint按目标库保留/剔除(AS [NOT] MATERIALIZED仅PG系支持,其余库混入即报语法错,ext区域位置级剔除无正则启发式);清除保留字集合测试顺序依赖
11、分页count与方言执行:count改写器守卫纳入minus/except/intersect集合运算(裸集合查询count(1)被塞进第一个分支致分页记录数静默失真);顶层group by+having子查询误判修复(括号深度扫描);sqlserver分页/top派生表包裹判定扩展为全部集合运算;ClickHouse/Impala的top/分页limit先包派生表再limit;DB2无FROM常量查询补SYSIBM.SYSDUMMY1;CrossDbAdapter自定义countSql改写前clone
12、DDL生成器:DB2主键列显式NOT NULL(否则SQLCODE=-542);Doris/StarRocks类型映射(TIMESTAMP_WITH_TIMEZONE→TIMESTAMPTZ/DATETIME、TIMESTAMP→DATETIME、Types.DATE补TIDB转DATETIME);Doris/SR无@MppTable时按键模型收口(默认UNIQUE/PRIMARY KEY+键列hash分布)、键列按键序前置为schema有序前缀
13、函数适配修正(仅既有转换器):ToChar/DateFormat/ToDate的java风格HH:mm归一、独立HH词边界归一、大写oracle形态YYYY/YY/DD/MI/SS、数值/日期模型判别精化、小写mm归位oracle月份、sqlserver的FORMAT引号归一与mm/mi歧义消解;pg系/HANA的to_date时间token改to_timestamp(时间被静默截断);Trim修饰符判定改掩码串(字面量内" from "误判丢原值)+trim(from x)省略字符形态标准组改单参trim;SubStr起点0统一归一为1+负起点字面量全族守卫(对齐mysql契约:|n|超串长返回空串);Instr的position参数引号感知切分+四参REGEXP_INSTR;GroupConcat支持within group(order by)/内嵌order by排序子句跨库渲染;DateDiff的oceanbase并入oracle分支;sqlite日期函数TEXT/INTEGER双形态运行时判别(原对TEXT列数值化致week族/unix_timestamp静默错值)
14、锁语义降级:sqlite任意lockMode返回空串按普通读执行(原拼" for update SKIP LOCKED "产出非法SQL,乐观锁CAS由UPDATE...WHERE承担);TDengine忽略锁模式并告警(实测FOR UPDATE报syntax error)
15、分页count缓存隔离再深化(参照6.0于2026-11-11的更新):缓存命名空间由sqlId@方言升级为sqlId+方言+实际数据源(CacheNamespace对象身份比较,WeakReference弱引用动态数据源,阈值1024回收已卸载数据源)——同方言多数据源(分库路由)count不再互相串用;条件key纳入有效租户集合——原实现无参数时直接返回sqlId完全跳过租户信息、authTenants为空时未回退getUserTenantId(与TenantFilterInterceptor口径不一致),租户隔离查询会复用其他租户的count;同一组租户按字典序拼装避免顺序不同产生多份缓存;remove(sqlId)连带清除所有方言与数据源缓存
16、batchUpdate并行分片修复:分片回调内误用全量dataSet(应为batchModel.getEntities()本分片实体集),并行分片时每个分片都执行全量数据造成跨分片重复执行
17、资源扫描三连修复(参照6.0于2026-11-11的更新):①jar内sql资源保留物理URL(buildJarEntryUrl构造jar:file:/x.jar!/entry),解析按该URL开流并setUseCaches(false)防Windows锁jar——原只存逻辑路径经TCCL开流,classes与依赖jar同名时恒读到classes、jar独有sqlId静默缺失;②EntityScanner嵌套jar经JarURLConnection.getJarFile()取内层jar——原getJarPath在第一个"!"截断,Spring Boot可执行jar(BOOT-INF/classes或嵌套jar)实体全量漏扫;③目录与jar统一AntPathUtils匹配器(**匹配0层目录)——原PathMatcher glob下"com.foo.**.entity"漏掉"com.foo.entity.X"基包直属类
18、动态SQL处理热路径性能优化(参照6.0于2026-11-11的更新,语义经SqlConfigParseUtilsEquivalenceTest差分锁定):"?"计数由正则扫描改逐字符计数(免子串拷贝);^锚定模式(and/or/where close/@blank起始)由find全串扫描改lookingAt;$锚定模式(where结尾/where 1=1/set结尾)改末尾256窗口+末字符预判(未命中回退全串保严格等价);括号组内悬挂and/or清理先逐字符探测再替换(预编译Pattern复用,绝大多数sql零正则执行)
19、VO映射计划缓存(参照6.0于2026-11-11的更新):reflectListToBean的set方法/方法类型/泛型/字段注解sqlType按(类+有序属性表+列类型+是否自动转换)构建一次缓存复用(putBounded上限2万,动态列场景防无界),高频查询免重复反射构建
20、移植6.0的原生ES SQL游标分页:Elastic.findPage对native-sql端点原直接抛UnsupportedOperationException,现按ES官方fetch_size+cursor游标分页实现——首页发query+fetch_size、续页发cursor+fetch_size顺序取页,只支持顺序翻页不支持跳页(pageNo不参与定位)、服务端不提供总数(recordCount保持0);返回的Page内部携带游标,调用方传回上次返回对象即续取下一页,取尽(响应无cursor)后再传回返回空页不再发请求(以rows为空作为循环终止条件是安全的);游标页响应不含columns,因此eql需配置fields属性以完成字段映射;多地址端点轮询不同协调节点不影响续页(游标编码分片上下文,同集群任意节点可恢复);HttpClientUtils重构出doPostBody(整体序列化请求体,不做sql模式包装)与doPostEntity(统一rest-client/直连两条执行路径),结构与6.0对齐(本侧为hc4+fastjson2形态)
21、ES栈JSON切换为JsonProvider抽象(与6.0对齐,2026-11-13):ElasticSearchUtils/ElasticSearchPlugin/ElasticSqlPlugin/link/Elastic四个文件与6.0逐字一致,HttpClientUtils的ES方法(doPost/doPostBody/doPostEntity/parseElasticResult)全部改走JsonProviders——ES特性不再硬绑fastjson2,仅装jackson2的classpath同样可用(JsonProvider随全量同步进入,jackson3候选已按jre8剔除,fastjson2仍为探测首位故存量行为不变);顺带修复ES rest路径多地址url拼接产生非法uri(改相对路径wrapPath,与6.0同款修法;原单地址以全量URL传给RestClient的形态碰巧可用,多地址必坏);rest翻译/JWT通用提交的httpclient5路径不受影响
22、发版前对齐审计修正(2026-11-13,逐hunk核验与6.0的全部残余差异):①ES直连路径wrapUrl多地址时取首节点并归一化全角分隔符(与6.0同款修复,多地址直连模式原必产生非法uri);②ElasticEndpoint的keystore文件缺失显式报错(KeyStore.load(null)会静默初始化空keystore,导致SSL握手失败难排查);③BeanUtil级联模型缓存恢复泛型声明(cascadeModels/parseCascadeModels与6.0一致);④SqlConfigParseUtilsTest以6.0当前文件重建(消除首轮文本块适配引入的断言换行漂移,与6.0差异收敛为9处纯文本块转换),方法顺序与6.0完全一致
23、合并6.0于2026-11-13的ES栈改进批次(全量以hc4+elasticsearch-rest-client等价实现,经ES 9.5.2真库13例全绿验证):①elastic查询统一走rest客户端——单地址/多地址/eql自定义url一致,直连httpclient路径整体移除(原单地址走每次新建client的直连路径,无连接池);②超时与字符集改为"endpoint默认+语句级覆盖":eql上显式配置的request/connection/socket-timeout与charset优先,未配置取ElasticEndpoint;超时组合与endpoint默认值不同的语句使用按组合缓存的独立客户端(客户端超时只能在构建时确定);③NoSqlConfigModel四个超时/字符集字段去除误导性@Deprecated,改为可空Integer+hasXxx探测;④wrapUrl/wrapPath合并为buildRequestPath,网关子路径由pathPrefix承载(url指向/_sql或/{index}/_search时自动剥离尾段防重复拼接);⑤池化keep-alive连接被服务端/LB单方面关闭(NoHttpResponseException/ConnectionClosedException)时重建请求重试一次;⑥doPost入参契约明确:sql模式传非CharSequence在发请求前快速失败,doPostBody用于游标分页等协议级请求体;⑦SqlToyContext对eql自定义url端点按url缓存(连接池随端点复用,destroy统一释放);⑧BeanUtil级联相关方法参数Class改Class<?>(与6.0一致);⑨jre8适配:httpclient4的rest client对4xx/5xx抛ResponseException,performRequest取回异常持有响应走parseElasticResult统一错误解析(rest5为直接返回响应体);真库测试的管理端请求由java.net.http改为HttpURLConnection。新增ElasticRealServerTest(真库13例:连接复用/超时覆盖/游标/pathPrefix/错误响应/端点复用)、HttpClientUtilsUriTest(16例)、HttpClientUtilsPoolTest(2例)、SqlToyContextElasticEndpointTest(1例)
24、fat-jar去重对Boot 3.2+失效修复(同步6.0于2026-11-13的两轮更新):①classes内层根判定补"classes/!/"形态——Boot 3.2+嵌套协议要求目录entry以/结尾,真实LaunchedClassLoader的classes根为jar:nested:/app.jar/!BOOT-INF/classes/!/,原只认"classes!/"(Boot 2.x/3.0经典形态)致coveredByNestedRoot对3.2+恒false,外层app.jar重复补根、同一sqlId两种URL各命中一次,breakWhenSqlRepeat默认true时阻断启动;②嵌套根匹配按四形态比对:经典jar:file:(URI编码)、nested:+编码路径(Boot 3.2/4.x用File.toURI().getRawPath()拼接,部署路径含空格/中文时为%xx编码而java.class.path给原始路径,单按原始路径比对会漏配)、nested:+原始路径(无前导斜杠)、nested:/+原始路径(带前导斜杠)——原nestedPath拼接对前导斜杠与编码形态均敏感,漏配同样致重复补根;新增coveredByNestedRootMatchesBothBootGenerations(两代五组断言)与coveredByNestedRootMatchesUrlEncodedPath(空格%20与中文路径编码形态)

# v5.2.9  2022-8-21
1、针对一下产品化的软件(适配多种数据库:mysql\oracle\postgres\db2\mssql),要求在一个数据库场景下可以测试相同的功能是否可以适配不同数据库

# v5.2.8  2022-8-11
1、支持动态增加缓存翻译配置和缓存更新检测

# v5.2.7  2022-8-6
1、增加将缓存数据以VO/DTO 对象类集合返回方法
public <T> List<T> getTranslateCache(String cacheName, String cacheType,Class<T> reusltType);
2、优化树型表结构封装wrapTreeTableRoute事务问题，将autoCommit=true改为了null不强制提交
3、getTableColumns(String tableName)方法增加字段:是否是索引、是否unique、索引名称三个属性

# v5.2.6  2022-7-24
1、增加了spring.sqltoy.columnLabelUpperOrLower属性，设置getMetaData().getColumnLabel(index)是否转大小写，默认为default，表示不做处理
2、支持以流模式获取查询结果

# v5.2.5  2022-7-22
1、改进save、saveAll等操作的默认值处理机制，通过对象填充默认值代替insert sql中nvl(?,'1') 模式

# v5.2.3  2022-7-1
1、增加OverTimeSqlHandler 提供超时执行sql的采集
调用方法: lazyDao.getSqlToyContext().getSlowestSql(10,true)
2、针对loadAll级联加载关联字段值为null报NPE问题修复

# v5.2.2  2022-6-23
1、优化nanotimeId主键生成策略，避免在一次取10万规模时存在偶发重复

# v5.2.1  2022-6-18
1、sqltoy抽离对spring的依赖，便于其他框架对sqltoy扩展【5.2.0】
2、针对mongo、elasticsearch 查询，修复mongo().entity(entity)对象传参失效问题【5.2.1】
3、MapKit增加了map(key,value)方法，便于构建单值map【5.2.1】

# v5.1.46 2022-06-11
1、缓存翻译配置支持多个配置文件,默认配置为:classpath:sqltoy-translate.xml;classpath:translates
2、select concat(id,'/',amt) from 查询出byte[] 数组,并映射到对象字符类型属性上的场景优化
3、where #[条件] limit 条件不成立变成了where limit ，增加了limit 关键词处理，同时补全where 1=1避免特殊情况
4、NumberUtil中数字转英文金额支持万亿以上单位

# v5.1.43 2022-05-28
1、修复postgresql identity主键策略保存返回id跟建表字段顺序有关的缺陷(identity 主键不在第一列)

# v5.1.42 2022-05-25
1、支持多字段in，例如:(id,type) in ((:ids,:types)) 或 (id,type) in (:ids,:types)

# v5.1.38 2022-05-18
1、优化级联加载OneToOne 关联多条的验证,当为多条抛出异常
2、针对loadAll 场景，优化逻辑兼容ManyToMany、ManyToOne
3、summary汇总求平均计算增加skip-single-row属性(默认false)，可设置单行分组记录不进行汇总求平均计算

# v5.1.36 2022-05-12
* 1、在sql xml的filters中扩展一个自定义条件参数处理器
* 2、优化wrapTreeTable组织树结构过程中idField数据类型判断，减少手工设置
* 3、unpivot列转行支持多组列转行(参见word文档)
* 4、@if()宏条件判断增强，支持无参数判断@if(1==1) 便于跟@loop等组合使用

# v5.1.33 2022-04-24
* 1、处理in条件查询语句参数数组长度超过1000场景的处理
```
 t.order_id (not) in (:orderIds) 转变成
( t.order_id in (?,?..) or t.order_id in (?,?..)) 或 
( t.order_id not in (?,?..) and t.order_id not in (?,?..))
```
* 2、findBySql(sql,map,resultType) 支持当查询单列时、resultType为原生类型，返回一维 List<T> 模式
* 3、分页页数超出范围处理策略参数:spring.sqltoy.pageOverToFirst默认值改为false(原本跳到第一页变为返回空集合)
* 4、升级spring等pom依赖版本

# v5.1.31 2022-03-29
* 1、兼容查询结果是空字符映射到数字等类型的处理
* 2、通过链式操作中deeply实现saveOrUpdateAllDeeply想要的功能:lazyDao.save().deeply(true).saveMode(SaveMode.UPDATE).many(entities)
* 3、优化sql日志输出，可以通过debug="true" 属性来控制日志是否输出

# v5.1.30 2022-03-21
* 1、修复updateByQuery因where参数为in (?) 模式导致参数长度和参数类型长度不一致缺陷

# v5.1.29 2022-03-19
* 1、修复summary算法，修复逆向汇总时add(0,createSummaryRows)改为addAll(0,createSummaryRows)
* 2、filters中的to-date 日期加减操作单位支持months、years

# v5.1.25 2022-02-13 
* 1、sql文件filters中增加clone方法
* 2、findByQuery(QueryExecutor query) 结果QueryResult增加List getFirstColumn(boolean distinct) 方法，便于提取结果集单列值形成一维数组

# v5.1.24 2022-01-18 
* 1、修复NumberUtil 数字转英文大写金额负数问题
* 2、优化ParamFilterUtils类，支持多个primary 参数过滤处理器场景
* 3、升级部分pom依赖版本

# v5.1.23 2022-01-04 
* 1、增加deleteByIds快捷删除方法
* 2、修复deleteByQuery中的ParamsFilter使其生效
* 3、优化缓存翻译cache-indexs配置错误引起的数组越界提示，提供完整的错误提示

# v5.1.22 2021-12-26
* 1、updateByQuery支持set field=field+1 模式的自依赖更新
* 2、findByQuery或findPageByQuery等QueryExecutor中可设置hiberarchy=true并通过对象中@OneToOne和@OneToMany将结果封装成对象层次结构返回

# 5.1.21 2021-12-19
* 1、去除多余的log4j2的依赖,sqltoy本身一直都不依赖log4j2(演示功能剥离时漏删除)
* 2、优化一些校验和错误提示

# 5.1.20 2021-12-11
* 1、升级log4j2依赖版本为2.15.0(实际sqltoy并不依赖log4j2,log4j2为多余的依赖，下版去除)
* 2、sql补全优化，如from table where xxx 情况下自动补全select *
* 3、增加一些容错校验判断

# 5.1.19 2021-12-04
* 1、修复updateByQuery功能对象或Map传where条件参数值的一个bug

# 5.1.18 2021-11-29
* 1、优化POJO注解解析，支持多级父类，适度优化代码书写

# 5.1.17 2021-11-18
* 1、增加 @ Translate 缓存翻译注解

# 5.1.16 2021-11-13
* 1、优化sql在跨数据库函数适配转换时支持函数嵌套
* 2、完善sqltoy中统一字段赋值，在oracle、db2、sqlserver场景下调用saveOrUpdate/All 时因无法判断是新增还是修
改，导致统一赋值中关于新增记录的诸如：创建人、创建时间等属性无法赋值，现通过组织merge into 语句时伪造成默认值形式实现
* 3、增强findEntity中select(fields) pojo属性名转表字段名称能力
* 4、增强sql中在特殊场景下使用@value(:sqlPart)引入sql片段时，做跨数据库函数适配

# 5.1.15 2021-11-10
* 1、增加数据库表字段值加密存储、查询解密，默认采用RSA算法实现
* 2、将脱敏变成接口化，框架提供默认实现，便于开发者扩展
* 3、增加MapKit便于快速构造Map进行传参

# 5.1.14 2021-10-29
* 1、优化executeSql增加存在分库分表场景
* 2、batchUpdate增加公共属性赋值(创建人、创建日期、修改人、修改日期等)
* 3、updateByQuery、deleteByQuery、updateFetch完善分库分表场景
* 4、优化sql中以？(问号)传参且有@fast()场景下按比例取Top记录和取随机记录时参数位置处理缺陷

# 5.1.13 2021-10-26
* 1、完善查询传参数合法性验证
* 2、升级依赖包版本

# 5.1.11 2021-10-20
* 1、修复5.1.9版本引起的分页查询sql语句中以？模式传参场景下的bug(:paramName模式不受影响)
* 2、优化sqlserver分页查询order by 语句在#[@if(:xxx==xxx1) order by field] 场景下@if 不成立时去除了order by 导致判断是否存在order by 缺陷

# 5.1.10 2021-10-18
* 1、增加统一数据权限传参和越权检查，参照文档统一字段处理章节配置
* 2、兼容sql中参数名称含中文的特殊场景
* 3、@loop(:paramName,sql片段)支持类似:staffInfos[i].birthday 对象子属性模式，为应对极端场景提供策略
* 4、代替group_concat的link对应的id-column改为id-columns支持多列分组(依旧兼容id-column)

# 5.1.8 2021-10-09
* 1、batchUpdate方法支持List传参数模式，同时支持子类属性
* 2、修复sql去除回车换行导致@if()中或(||)符号被替换的bug

# 5.1.6 2021-09-28
* 1、排查修复db2 updateSaveFetch锁语句为for update with rs
* 2、优化queryResult中labelTypes类型处理(针对存在缓存翻译、格式化场景改变了结果类型)
* 3、升级依赖库版本

# 5.1.4 2021-09-17
* 1、findEntity可以用entity查询但返回结果类型是dto
* 2、优化IdUtil产生主键依赖的通过ip获取serverId场景，规避无网卡情况下无法获取ip的特殊情况
* 3、优化sql日志输出，减少过多的空白影响sql阅读
* 4、增强部分跨数据库sql函数自适应

# 5.1.3 2021-09-15
* 1、增加获取数据库表信息和表字段信息功能

# 5.1.2 2021-09-07
* 1、修复updateSaveFetch复合主键场景下的bug，遗漏了条件中的and
* 2、修复sqlite数据库identity主键策略insert的缺陷
* 3、优化saveOrUpdate，增加当主键值为null时直接走save操作

# 5.1.0 2021-09-01
* 1、针对类似库存台账、客户资金帐等强事务、高并发场景，提供updateSaveFetch新的一次数据库交互完成锁查询、更新、记录不存在则插入、返回的全过程的方法

# 5.0.13 2021-08-26
* 1、支持数据库表字段默认值为空白的场景(配合quickvo-4.18.18版本)
* 2、delete级联删除时增加了级联字段值是否为null的验证(针对级联字段非主键场景)，当为null抛出非法异常

# 5.0.12 2021-08-21
* 1、修复NumberUtil类数字转中文金额过亿元万位数全为零的一个缺陷
* 2、elastic sql http模式执行下增加@blank(:name)和@value(:name)

# 5.0.11 2021-08-17
* 1、优化重复sqlId处理，进行集中提示并做异常退出处理
* 2、依赖的jar包版本升级

# 5.0.9 2021-08-5
* 1、支持impalajdbc，主要针对kudu进行了集成，进一步增强大数据体系下的应用
* 2、findEntity的EntityQuery增加了groupBy()和having() 参数设置
* 3、优化支持elasticsearch原生sql取top记录的sql组织方式
* 4、优化sql文件加载日志提示

# 5.0.7 2021-07-14
* 1、修复oracle数据库oracle.sql.TIMESTAMP 转LocalDateTime的支持

# 5.0.6 2021-07-13
* 1、优化查询过程中首次调用缓存无法打印查询自身sql日志，因sql日志在当前线程中，调用缓存时会冲掉当前线程中的日志

# 5.0.5 2021-07-11
* 1、修复分页并行查询时，用到缓存翻译，且缓存正好是第一次被加载导致当前线程日志被置空产生的异常

# 5.0.3 2021-07-7
* 1、查询参数findBySql(String sql,Map paramsMap,Class resultType) map支持多层子对象属性
* 2、SqlToyDaoSupport中增加findPageBySql(final Page page, final String sqlOrNamedSql,
final Map<String, Object> paramsMap, Class voClass) 方法

# 5.0.1 2021-07-01
* 1、修复生成POJO含schema时生成update语句时2次拼接schema的错误

# 5.0.0 2021-06-23
* 1、规整4.x版本的代码目录，使其更加科学
* 2、去除executor目录，将QueryExecutor 对外的模型统一移入model目录下面
* 3、将非对外的内部模型移入到model.inner 包下面，将一些配置化的模型移入到config.model下面
* 4、将PaginationModel 改为Page，并将PageNo 由Long改为long，避免需要写1L，简化书写
* 5、优化support下面的LinkSupport，BaseSupport
* 6、剔除掉LinkSupport和BaseSupport，合并到SqlToyDaoSupport
* 7、去除一些根本用不到的方法，避免产生疑问和混淆，使得SqlToyDao更加清晰
* 8、去除updateFetchTop、updateFetchRandom
* 9、去除：public Long executeSql(String sqlOrNamedSql, Serializable entity, ReflectPropsHandler reflectPropertyHandler)带有reflectPropertyHandler 的开放方法
* 10、去除@ListSql @PageSql @LoadSql 这些注解，尽量让使用方法归一
* 11、去除ObtainDataSource，避免跟DataSourceSelector产生功能重叠
* 12、将ConnectonFactory移入org.sagacity.sqltoy.plugins.datasource包下
* 13、剔除findAll方法，用findEntity(Class voClass,null) 代替findAll方法属于极小众方法
* 14、并行查询设置分页模型方法：pageMode(Pagination pageModel)改为page(Page page)
* 15、增加loadEntity方法，通过EntityQuery获得单条记录：
 public <T extends Serializable> T loadEntity(Class<T> entityClass, EntityQuery entityQuery);
* 16、增加numFmt（numberFormat) 对英文金额转大写的支持
   <number-format columns="total_amt" format="capital-en"/>
* 17、删除对SybaseIQ数据库的支持
* 18、优化部分不使用的代码和注释

# v4.18.25 2021-06-08
* 1、修复oracle无主键表保存操作一个NPP错误
* 2、优化defaultDataSource获取模式，适应dynamic-datasource插件场景
* 3、在sqlToyContext中扩展了ConnectionFactory 供自定义获取当前ThreadLocal中的connection的机制，为非spring场景做铺垫

# v4.18.22 2021-05-26
* 1、在findEntity中EntityQuery可以设置fetchSize
* 2、在sqltoyContext中可以全局设置fetchSize,如: spring.sqltoy.fetchSize=200
* 3、convertType 支持空集合返回空集合
* 4、针对一些特殊原因导致表名是数据库关键词的处理支持

# v4.18.21 2021-05-21
* 1、修复elasticsearch sql查询的一个NPP错误
* 2、date-format增加locale选项，支持英文等日期格式化
* 3、针对分页和取top记录和取随机记录方法适度进行了规整，避免每个方言里面重复书写

# v4.18.18 2021-04-26
* 1、优化极端场景下sql中单行注释处理

# v4.18.13 2021-04-15
* 1、增加DataSourceSelector扩展，提供在多数据源特殊场景下可自行扩展

# v4.18.8 2021-03-24
* 1、优化clickhouse修改和删除操作，增加对dorisdb的支持

# v4.18.7 2021-03-12
* 1、兼容pojo或dto的属性名称含下划线的特殊场景，如：staff_name 和对应的getStaff_Name()
* 2、分页页号越界时可统一配置是否从第一页开始:spring.sqltoy.pageOverToFirst默认为true
* 3、列转行允许将结果映射到vo/pojo,map等类型上
* 4、优化loadAll复合主键场景下的处理逻辑以及附带的级联加载逻辑

# v4.18.3 2021-2-26
* 1、级联操作进行优化，精简级联配置，增加OneToOne类型的支持

```java
	// 可以自行定义oneToMany 和oneToOne
	// fields:表示当前表字段(当单字段关联且是主键时可不填)
	// mappedFields:表示对应关联表的字段
	// delete:表示是否执行级联删除，考虑安全默认为false(有实际外键时quickvo生成会是true)
	@OneToOne(fields = { "transDate", "transCode" }, mappedFields = { "transDate", "transId" }, delete = true)
	private ComplexpkItemVO complexpkItemVO;
```
* 2、修复xml定义sql中number-format和date-format多个参数换行没有trim的缺陷
* 3、优化cache-arg 反向通过名称匹配key，将之前字符串包含变为类似数据库like模式，可以实现：中国 苏州 带空格的模式匹配
* 4、quickvo 进行级联优化适配升级，版本4.18.3

# v4.13.11 2020-7-31
* 1、修复EntityManager中对OneToMany解析bug(4.13.10 版本已经调整)。

```java
for (int i = 0; i < idSize; i++) {
	// update 2020-7-30 修复取值错误,原:var = oneToMany.mappedFields()[i];
	var = oneToMany.fields()[i];
	for (int j = 0; j < idSize; j++) {
		idFieldName = idList.get(j);
		if (var.equalsIgnoreCase(idFieldName)) {
			// 原mappedFields[j] = var;
			mappedFields[j] = oneToMany.mappedFields()[i];
			mappedColumns[j] = oneToMany.mappedColumns()[i];
			break;
		}
	}
}
```
* 2、修复loadCascade时Class... cascadeTypes 模式传参判空处理错误，导致无法实际进行加载(4.13.7 版本修改导致)

```java
protected <T extends Serializable> T loadCascade(T entity, LockMode lockMode, Class... cascadeTypes) {
	if (entity == null) {
		return null;
	}
	Class[] cascades = cascadeTypes;
	// 当没有指定级联子类默认全部级联加载(update 2020-7-31 缺失了cascades.length == 0 判断)
	if (cascades == null || cascades.length == 0) {
		cascades = sqlToyContext.getEntityMeta(entity.getClass()).getCascadeTypes();
	}
	return dialectFactory.load(sqlToyContext, entity, cascades, lockMode, this.getDataSource(null));
}
```

* 3、全部修复update级联时，在mysql、postgresql子表采用原生sql进行saveOrUpdateAll的bug，分解为:先update后saveIgnoreExist模式
* 4、提供代码中动态查询增加filters,便于今后文本块应用sql直接写于代码中情况下可以动态调用缓存翻译、filters等功能

```java
@Test
public void findEntityByVO() {
	List<StaffInfoVO> staffVOs = sqlToyLazyDao.findEntity(StaffInfoVO.class,
			EntityQuery.create().where("#[staffId=:staffId]#[and staffName like :staffName] #[ and status=:status]")
					.values(new StaffInfoVO().setStatus(-1).setStaffName("陈").setStaffId("S0005"))
					.filters(new ParamsFilter("status").eq(-1)).filters(new ParamsFilter("staffName").rlike())
					.filters(new ParamsFilter("staffId").primary()));
	System.err.println(JSON.toJSONString(staffVOs));
}
```

# v4.8.2 2019-10-12
* 1、修复#[@if(:param==null) and t.name=:name] 其中:param为null则剔除整个#[] 之间sql的不合理规则
* 2、开放TranslateCacheManager的扩展注入，便于可以替换目前的默认实现
* 3、增加了缓存更新检测的集群节点时间差异参数[sqltoy-translate.xml配置]，保障集群环境下缓存更新检测的时效：
   <cache-update-checkers cluster-time-deviation="1">

# v4.8.1 2019-09-24
* 1、优化将查询部分PreparedStatement 原: ResultSet.TYPE_SCROLL_INSENSITIVE 改为ResultSet.TYPE_FORWARD_ONLY，提升效率。
* 2、修复根据方言提取sql部分缺陷。

# v4.8.0 2019-09-17
* 1、调整了plugin包为plugins，下面的类目录做了适当调整，便于今后扩展
* 2、大幅优化改进跨数据库函数替换处理模式，将之前执行时函数替换改进为缓存模式，相同数据库类型的存在则直接提取，不存在则进行函数替换并放入缓存中，大幅提升效率
* 3、优化了IUnifyFieldsHandler接口，增加public IgnoreCaseSet forceUpdateFields()方法，便于提供统一公共字段强制修改策略，如最后修改时间

```java     
    /* (non-Javadoc)
	 * @see org.sagacity.sqltoy.plugins.IUnifyFieldsHandler#forceUpdateFields()
	 */
	@Override
	public IgnoreCaseSet forceUpdateFields() {
		//强制updateTime 和 systemTime 进行修改
		IgnoreCaseSet forceUpdates=new IgnoreCaseSet();
		forceUpdates.add("updateTime");
		forceUpdates.add("systemTime");
		return forceUpdates;
	}
```
* 4、修复函数替换sysdate 无括号匹配处理的缺陷
* 5、其他一些优化

# v4.6.4 2019-09-10
* 1、改进缓存更新检测机制由timer定时改为线程内循环检测。
* 2、改进shardingDataSource检测机制由Timer定时改为线程内循环检测
* 3、修复DTO 中当同时有 isName 和 Name （isXXXX 和 XXXX 字段）时映射错误,强化isXXXX形式是boolean类型判断。
* 4、增强函数to_char和date_format 跨数据库时自动替换，实现mysql和oracle等情况下sql的通用性
* 5、升级fastjson依赖版本
* 6、其他一些优化

# v4.6.2 2019-08-26
* 1、优化SQL文件发生变更重新加载的机制，变成独立的进程进行文件变更监测，代替原来根据sqlId获取sql内容时检测机制。
* 2、增强了缓存翻译缓存初始化文件策略
* 3、增加多数据源连接信息debug输出，便于开发阶段识别
* 4、增加了容器销毁时自动销毁定时检测任务和缓存管理器

```xml
<bean id="sqlToyContext" class="org.sagacity.sqltoy.SqlToyContext" init-method="initialize" destroy-method="destroy">
</bean>
```
	
# v4.6.0 2019-08-12
* 1、全面支持jdk8 的LocalDate、LocalDateTime、LocalTime 日期类型；
* 2、优化EntityManager 解析对象的代码，避免子类中定义父类中属性导致被覆盖问题；
* 3、quickvo也同步进行了修改，默认类型为jdk8的日期类型
* 4、提交sqltoy-showcase 范例代码，请参见src\test 下面的用例 和 src\main\resources 下面的配置生成vo请参见sqltoy-showcase\tools\quickvo 下面的配置

# v4.5.3 2019-07-19
* 1、优化一些注释
* 2、增强泛型支持，避免：(VO)load(xxxVO) 这种前面需要强转换的操作
* 3、增强with as 语法几种模式的解析，如：with t1 (p1,p2) as () select * from t1 模式
* 4、sql文件变更解析改成同步机制，避免应用启动阶段因个别任务执行sql导致重复加载
* 5、sql模型增加是否有union语法的判断变量并优化部分机制，避免执行过程中去解析判断是否有union 和with as语法，从而提升效率。

# v4.5.2 2019-07-16
* 1、将统一接口层面的异常抛出去除，统一内部抛出RuntimeException，避免开发者强制要进行异常捕获处理（关键更新，因此版本号从4.3升级到4.5，但不影响之前的使用）
* 2、cache-arg 缓存条件转换二级过滤逻辑bug修复。
* 3、sql查询filter中to-date 过滤处理器里面增加了first_week_day，last_week_day 类型，取指定日期所在周的第一和最后一天
* 4、部分注释增强和少量代码优化
* 5、针对jdk11 进行了适应性代码改造，将已经废弃的写法重新依据新标准改写，因此sqltoy完全可以在jdk8和以后的版本中应用
* 6、增强对update xx set #[, field=？ ] 场景语句set 和 后续语句连接存在多余的逗号问题的兼容处理

# v4.3.12 2019-06-27
* 1、修复select * from table where instr(a.name,'xxx?x') and a.type=:type 形式查询问号导致的问题
* 2、放开参数条件名称不能是单个字母的限制，如 where a.name like :n ，单个字母参数命名一般不严谨，不建议如此简化，基本无法表达意思，考虑有些开发思维不够严谨，特此兼容
* 3、优化sql执行时长超过阀值的打印日志格式，便于从日志中快速找到性能慢的sql
* 4、优化部分代码，明确Exception的类型，避免部分条件检查直接抛出Exception，而是明确具体的条件非法或其他的准确的异常，避免事务控制时无法判断RunException 还是checkException

# v4.3.10 2019-05-08
* 1、支持elasticsearch6.x版本的restclient
* 2、强化sql查询固定参数中的问号处理
* 3、注释优化

# v4.3.7.2 2019-04-12
* 1、修复sql文件加载剔除非相同方言的sql文件的bug

# v4.3.7 2019-04-02
* 1、增加数字格式化精度设置(四舍五入、去位、进位等)
* 2、增加基于springsecurity安全框架下通用字段的赋值实现(可选,根据项目情况选择使用，不影响项目)

# v4.3.6.1 2019-02-25
* 1、修复查询语句中to-date('2019-01-01 12:20:30') 给定固定值情况下将:dd 作为:paramNamed 变量参数条件问题
* 2、强化分页查询对分组和统计型语句的判断，解决因为子查询中存在统计函数，将sql误判为统计型查询，count语句没有最优化
* 3、优化缓存条件过滤，未匹配情况下的赋值问题

# v4.3.6 2019-02-22
* 1、修复sql中别名参数正则表达式，避免to-date('2019-02-01 12:21:30','yyyy-MM-dd HH:mm:ss') 直接将具体数值写入sql时未能区分出:paramNamed 格式
* 2、优化缓存条件筛选过滤机制，当未匹配上时返回指定值

# v4.3.5 2019-01-28
* 1、优化redis全局业务主键生成格式，变成sqltoy_global_id:tableName:xxxxx 树形格式，之前是sqltoy_global_id_tablename_xxx 导致redis里面结构不清晰

# v4.3.4 2019-01-22
* 1、优化缓存检测更新时间，按照:yyyy-MM-dd HH:mm:ss 格式，避免检测存在毫秒级判断误差

# v4.3.3 2019-01-15
* 1、增加从缓存中模糊查询获取sql条件中的key值，直接作为条件参与查询，避免sql中关联模糊查询，从而简化sql并提升查询性能

# v4.2.22 2018-12-16
* 1、filter equals 判断当 时，当参数是日期类型对比异常，增加容错性。
* 2、将中文金额的圆统一成元，2004年后国家统一标准
* 3、修复缓存翻译定时检测参数处理问题

# v4.2.20 2018-11-27
* 1、mysql8 锁记录语法优化为 for update [of table] skip locked
* 2、对代码进行注释加强

# v4.2.17 2018-11-10
* 1、sql剔除末尾的分号和逗号，增强容错性，分号开发者会经常从客户端copy过来容易忘记剔除
* 2、在mysql中带有sum等统计函数的查询，结果集存在全是nulll的情况(一般结果就一条)，sqltoy通过sql中增加注释--#ignore_all_null_set# 方式告诉框架进行剔除，避免无效记录

# v4.2.16 2018-10-18
* 1、修复当设置缓存翻译配置文件为空白时，文件加载错误的bug
* 2、优化部分代码性能和规范一些正则表达式的统一定义

# v4.2.15 2018-9-30
* 1、修复不使用缓存翻译时，未对文件是否存在进行判断。
* 2、修复sql语句中进行注释时，先剔除-- xx -- 行注释，导致注释模式被剔除中间部分导致失效

# v4.2.14 2018-9-17
* 1、支持多个sql配置路径

```xml
<property name="sqlResourcesDir" value="classpath:com/sagframe;classpath:sqltoy" />
```

# v4.2.13 2018-9-6
* 1、修复业务主键跟数据库主键属于同一个字段时的长度控制问题
* 2、修复业务主键跟数据库主键同一个字段批量保存时的生成参数未指定正确问题

# v4.2.10 2018-8-24
* 1、修复分页查询组合count sql时：select a,from_days() days from table 取from位置bug

# v4.2.8 2018-6-5
* 1、增加日期格式化和数字格式化

```xml
<sql id="companyTrans">
    <!-- 敏感数据安全脱敏 -->
	<secure-mask columns="account_code" type="public-account"/>
	<secure-mask columns="link_tel" type="tel"/>
	<!-- 日期格式化 -->
	<date-format columns="trans_date" format="yyyy-MM-dd"/>
	<!-- 数字格式化,分:#,###.00 、capital、capital-rmb 等形式 -->
	<number-format columns="total_amt" format="capital-rmb"/>
</sql>
```

# v4.2.7 2018-5-28
* 1、业务主键策略可以根据多个字段组合形成。quickvo业务主键配置：  1),signature 增加${}引用related-columns 设置相关的列的值，@case() 进行类似oracle的decode函数处理，@df(${xxx},fmt) 对日期进行格式化，第一个参数缺省表示当天，第二个参数缺省为:yyMMdd。
    2)，related-columns可以维护多个数据库字段，用逗号分隔。

```xml
   <business-primary-key >
       <table name="OD_CONTRACT_INFO" column="CONTRACT_ID" 
          signature="${periodType}@case(${orderType},P,PO,S,SO,BN)${tradeType}@df(yyMMdd)" 
         related-columns="periodType,orderType,tradeType" length="12" generator="redis" />
   </business-primary-key>
```
* 2、缓存翻译可以一组代码进行同时翻译。如:某个字段结构是A,B,C这种格式，翻译结果为:A名称,B名称,C名称：

```xml
     <translate cache="dictKeyNameCache" columns="SEX_TYPE" split-regex="," link-sign=","/>
```

# v4.2.6 2018-5-19 
* 1、修复mysql、postgresql 执行saveOrUpdate时报：发生SQL 错误 [1048] [23000]: Column 'NAME' cannot be null

# v4.2.5 2018-5-12
* 1、修复mysql8.0 树形表设置节点路径时报sql错误的问题。

# v4.2.4 2018-5-3
* 1、修复@if（:param=='value' && :param1=='-1'）带单双引号后面紧跟+_符号的逻辑处理。
* 2、优化原生elasticsearch json语法解析错误提醒。
* 3、修复 elastic suggest 场景查询无法处理的问题
* 4、修复分页查询count语句优化处理时，在select from 之间有order by语句时处理异常问题。

# v4.2.3 2018-4-12
* 1、优化pom依赖,避免每次依赖oracle和其它一下特定需求情况下的依赖。
* 2、优化查询传参数验证提醒。
* 3、优化分页查询取count记录数时sql判断order by 并剔除的判断逻辑，确保剔除的精准。

# v4.2.2 2018-3-31
* 1、缓存翻译全部改为ehcache3.5.2版本，无需再定义cacheManager和ehcache.xml等，大幅减少配置。
* 2、缓存翻译采用了新的xml schema，支持sql、rest、service等策略。
* 3、缓存翻译增加了主动侦测数据是否发生变化，然后清空缓存的功能，且配置灵活，支持不同时间不同频率。
## bug修复：
* 1、sql语句@if(a== 'xxx' )逻辑判断，等号后面对比数据有空格时判断错误问题。
* 2、修复elasticsearch Sql查询时select count(*) count from xxxxx 没有group 时没有判断为聚合查询的bug。

# v4.1.0 2018-2-20
* 1、正式支持elasticsearch（两种模式:1、通过elasticsearch-sql模式和json原生模式）,已经经过项目应用。
* 2、正式支持redis集中式主键策略，已经正式项目应用通过。
* 3、正式支持redis缓存翻译，已经可以同时支持ehcache和redis
* 4、修复sql参数过滤的一个bug，将默认blank处理作为第一处理顺序。
* 5、对schema xsd文件进行了调整优化
* 6、quickvo 支持swagger api

# v4.0.9 2018-2-3
* 1、支持elasticsearch以及elasticsearch-sql插件

# v3.2.2 (2017-2-28)
* 1、优化取总记录数查询sql分析,排除统计性查询用分页形式查询产生的记录数量错误
* 2、更新依赖包

# v3.2.1 2016-12-1
* 1、修复pivot行转列的参照category列排序问题

# v3.2版本(2016年11月25日发布)
* 1、增加unpivot 列转行功能
* 2、修改了存储过程调用模式，剔除掉存储过程分页查询，修复oracle存储过程返回结果的执行错误
* 3、删除StoreUtils类
* 4、sql语句中增加#[@blank(:paramNamed) sql] 控制特性，便于组织sql
* 5、增加分页优化功能，避免每次都查询2次，在查询条件一致的情况下不再查询分页总记录数

```xml
<page-optimize alive-max="100" alive-seconds="900"/>
```
