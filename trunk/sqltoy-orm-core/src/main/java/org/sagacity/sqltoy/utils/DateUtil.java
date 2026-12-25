package org.sagacity.sqltoy.utils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Time;
import java.sql.Timestamp;
import java.text.DateFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collection;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.model.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 日期处理支持类，提供日常工作中的所有日期的操作处理
 * @author zhongxuchen
 * @version v1.0,Date:2008-12-14
 * @modify Date:2012-08-27 对日期的格式化增加了locale功能
 * @modify Date:2015-08-08 对parseString功能进行了优化,对英文和中文日期进行解析,同时优化了格式判断的逻辑
 * @modify Date:2019-10-11 支持LocalDate、LocalTime、LocalDateTime等新的日期类型
 * @modify Date:2023-12-05 强化英文日期的解析以及localTime、localDateTime格式化，提升格式化精度
 */
@SuppressWarnings({ "unused" })
public class DateUtil {

	// update 2026-9-8 解析热路径正则预编译
	private static final java.util.regex.Pattern BLANK_NORMALIZE_PATTERN = java.util.regex.Pattern
			.compile("[\\s\\u00A0\\u202F\\u3000]+");

	private static final java.util.regex.Pattern SPACE_PATTERN = java.util.regex.Pattern.compile("\\s+");
	// update 2026-9-14 ISO日期时间中日期与时间的分隔符T:dateStr.replaceFirst(「(?i)T」,「
	// 」)每次解析隐式编译,
	// ISO日期时间(2026-09-14T10:00:00)是逐行读取的常见形态,预编译为静态Pattern
	private final static Pattern ISO_T_PATTERN = Pattern.compile("(?i)T");
	/**
	 * 定义日志
	 */
	private final static Logger logger = LoggerFactory.getLogger(DateUtil.class);

	private static final String[] CHINA_DATE_KEYS = { "○", "О", "0", "Ο", "O", "零", "〇", "一", "二", "三", "四", "五", "六",
			"七", "八", "九", "十", "年", "月", "日", "时", "分", "秒" };
	private static final String[] CHINA_DATE_KEY_MAP = { "0", "0", "0", "0", "0", "0", "0", "1", "2", "3", "4", "5",
			"6", "7", "8", "9", "10", "-", "-", " ", ":", ":", " " };

	/**
	 * 英文月份名称
	 */
	private static final String[] MONTH_ENGLISH_NAME = { "January", "February", "March", "April", "May", "June", "July",
			"August", "September", "October", "November", "December" };
	private static final String[] MONTH_ENGLISH_NAKE = { "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep",
			"Oct", "Nov", "Dec" };
	private final static Pattern MONTH_PATTERN = Pattern
			.compile("(?i)(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\\s");
	/**
	 * 中文星期的名称
	 */
	private static final String[] WEEK_CHINA_NAME = { "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日" };
	private static final String[] WEEK_ENGLISH_NAME = { "Monday", "Tuesday", "Wednesday", "Thursday", "Friday",
			"Saturday", "Sunday" };
	private static final String[] WEEK_ENGLISH_NAKE = { "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun" };
	private final static Pattern WEEK_PATTERN = Pattern.compile("(?i)(Mon|Tue|Wed|Thu|Fri|Sat|Sun)\\s");
	private final static Pattern DAY_PATTERN = Pattern.compile("(?i)\\s\\d{1,2}(st|th|nd|rd)?\\s");
	// update 2026-9-14 parseEnglishDate的月/星期名替换预编译:按名称动态compile(「(?i)」+name)共23次,
	// 英文日期(如「14 Sep 2026」)在文件导入等场景逐行解析时开销显著;各替换保持原有先后次序
	private static final Pattern[] MONTH_ENGLISH_PATTERNS = compileInsensitive(MONTH_ENGLISH_NAME);
	private static final Pattern[] WEEK_ENGLISH_PATTERNS = compileInsensitive(WEEK_ENGLISH_NAME);
	private final static Pattern SEPT_PATTERN = Pattern.compile("(?i)Sept\\s");
	private final static Pattern THURS_PATTERN = Pattern.compile("(?i)Thurs\\s");
	private final static Pattern THUR_PATTERN = Pattern.compile("(?i)Thur\\s");
	private final static Pattern TUES_PATTERN = Pattern.compile("(?i)Tues\\s");

	private static Pattern[] compileInsensitive(String[] names) {
		Pattern[] patterns = new Pattern[names.length];
		for (int i = 0; i < names.length; i++) {
			patterns[i] = Pattern.compile("(?i)" + names[i]);
		}
		return patterns;
	}

	// 超过十的中文，前后数字均可选，覆盖"十五"、"二十"、"二十一"等形式
	private final static Pattern MORE_TEN_PATTERN = Pattern.compile("([一二三四五六七八九])?\\十([一二三四五六七八九])?");

	// 中文数字字符，用于"X十Y"形式转数值
	private static final String CN_DIGITS = "一二三四五六七八九";

	/**
	 * 英文日期的几种格式
	 */
	private static final Collection<String> DEFAULT_DAY_PATTERNS = Arrays
			.asList(new String[] { "MMM dd yyyy", "MMM dd z yyyy" });
	private static final Collection<String> DEFAULT_WEEK_DAY_PATTERNS = Arrays
			.asList(new String[] { "EEE MMM dd yyyy", "EEE MMM dd z yyyy" });
	private static final Collection<String> DEFAULT_TIME_PATTERNS = Arrays
			.asList(new String[] { "MMM dd HH:mm:ss z yyyy", "MMM dd HH:mm:ss yyyy", "MMM dd yyyy HH:mm:ss",
					"MMM dd yyyy HH:mm:ss z", "MMM dd HH:mm yyyy", "MMM dd yyyy HH:mm" });
	private static final Collection<String> DEFAULT_WEEK_TIME_PATTERNS = Arrays.asList(new String[] {
			"EEE MMM dd HH:mm:ss z yyyy", "EEE MMM dd HH:mm:ss yyyy", "EEE MMM dd yyyy HH:mm:ss z",
			"EEE MMM dd yyyy HH:mm:ss", "EEE MMM dd HH:mm yyyy", "EEE MMM dd yyyy HH:mm", "EEEE dd-MMM-yyyy HH:mm:ss",
			"EEEE dd-MMM-yyyy HH:mm:ss z", "EEEE dd-MMM-yy HH:mm:ss z", "EEEE dd-MMM-yy HH:mm:ss" });

	private final static Pattern DAYTH_PATTERN = Pattern.compile("(?i)\\s\\d{1,2}(st|th|nd|rd)\\s");
	private final static Pattern TIME_PATTERN = Pattern.compile("\\d{1,2}\\:\\d{1,2}");
	private final static Pattern TIME_DOT_PATTERN = Pattern.compile("\\d\\.\\d");
	// 末尾时区信息：±HH:mm(可带[时区ID]) 或 ISO-8601 的 UTC 标识 Z；
	// 裸 Z 若不剥离会残留在符号剥离后的数字串里，被补零成"Z00000"导致解析失败
	private final static Pattern ZONED_TIME_PATTERN = Pattern
			.compile("((\\+|\\-)\\d{1,2}\\:\\d{2}(\\[[a-z|A-Z|\\/|\\_]+\\])?|[Zz])$");

	// 日期分隔符(-、/、.)后跟单位数月或日(如2024/1/5、2024.1.5)时用于补零，时间部分的:和小数秒不受影响
	private final static Pattern DATE_PATTERN = Pattern.compile("(\\d{2,4})[-/.](\\d)(?=[-/.])|[-/.](\\d)(?=\\s)");

	/**
	 * 定义日期的格式
	 */
	public final static class FORMAT {
		public final static String YEAR_MONTH = "yyyy-MM";

		/**
		 * 6位日期格式
		 */
		public final static String DATE_6CHAR = "yyMMdd";

		/**
		 * 8位日期格式
		 */
		public final static String DATE_8CHAR = "yyyyMMdd";

		/**
		 * 点号日期格式
		 */
		public final static String DATE_DOT = "yyyy.MM.dd";

		/**
		 * 反斜杠日期格式
		 */
		public final static String DATE_SLASH = "yyyy/MM/dd";

		/**
		 * 横杠日期格式
		 */
		public final static String DATE_HORIZONTAL = "yyyy-MM-dd";

		/**
		 * 日期时间(日期点号分割)
		 */
		public final static String DATETIME_DOT = "yyyy.MM.dd HH:mm:ss";

		/**
		 * 日期时间(日期反斜杠)
		 */
		public final static String DATETIME_SLASH = "yyyy/MM/dd HH:mm:ss";

		/**
		 * 日期时间(日期横杠)
		 */
		public final static String DATETIME_HORIZONTAL = "yyyy-MM-dd HH:mm:ss";
	}

	private DateUtil() {

	}

	/**
	 * 将日期字符串或时间转换成时间类型 日期字符串中的日期分隔符可是:"/",".","-"， 返回时间具体到秒 只提供常用的日期格式处理
	 * 
	 * @param data   日期字符串或日期对象，支持字符串、Date、LocalDate、LocalDateTime以及毫秒数值等类型
	 * @param format 日期格式，如yyyy-MM-dd；为null时自动识别格式
	 * @return 解析后的日期时间对象，解析失败返回null
	 */
	public static Date parse(Object data, String format) {
		return parse(data, format, null);
	}

	public static Date parse(Object data, String format, Locale locale) {
		if (null == data) {
			logger.error("The date string is null!");
			return null;
		}
		if (data instanceof String) {
			return parseString((String) data, format, locale);
		}
		if (format == null) {
			return convertDateObject(data, null, locale);
		}
		// 非字符串
		String result = formatDate(data, format, locale);
		return parseString(result, format, locale);
	}

	public static Date parseString(String dateStr) {
		return parseString(dateStr, null, null);
	}

	/**
	 * 去除字符串中的时区信息，避免时间解析错误
	 * 
	 * @param dateVar 日期字符串，末尾可带±HH:mm或[时区ID]形式的时区信息
	 * @return 去除时区部分后的字符串，不含时区信息时原样返回
	 */
	private static String removeZoneInfo(String dateVar) {
		Matcher m = ZONED_TIME_PATTERN.matcher(dateVar);
		if (m.find()) {
			return dateVar.substring(0, m.start());
		}
		return dateVar;
	}

	/**
	 * 将日期字符串或时间转换成时间类型 日期字符串中的日期分隔符可是:"/",".","-"， 返回时间具体到秒 只提供常用的日期格式处理
	 * 
	 * @param dateVar    日期字符串，支持横杠/点号/斜杠分隔、单位数月日补齐、中英文日期、13位毫秒值等形式
	 * @param dateFormat 指定的日期格式，如yyyy-MM-dd；为null或空白时自动识别格式
	 * @param locale     地区信息，为null时使用系统配置的默认区域
	 * @return 解析后的日期时间对象，dateVar为null、空白或解析失败返回null
	 */
	public static Date parseString(String dateVar, String dateFormat, Locale locale) {
		if (dateVar == null) {
			return null;
		}
		// update 2026-9-8 空白归一化:各类空白(含全角空格、不间断空格等非标准空白)统一压缩为单空格,容忍复制粘贴产生的不规范空格
		// 正则预编译(避免String.replaceAll每次隐式编译)
		String dateStr = BLANK_NORMALIZE_PATTERN.matcher(dateVar).replaceAll(" ").trim();
		if ("".equals(dateStr) || dateStr.toLowerCase(Locale.ROOT).equals("null")) {
			return null;
		}
		// 去除时区信息
		dateStr = removeZoneInfo(dateStr);
		String realDF = null;
		boolean isLocalDateTime = false;
		boolean isLocalTime = false;
		boolean hasFmt = false;
		if (dateFormat != null && !dateFormat.trim().equals("")) {
			realDF = dateFormat;
			hasFmt = true;
		} // 英文日期格式(2个以上字母)
		else if (StringUtil.matches(dateStr, "[a-zA-Z]{2}")) {
			return parseEnglishDate(dateStr, locale);
		} else {
			// 中文日期格式
			if (StringUtil.matches(dateStr, "[年月日时分秒]")) {
				dateStr = parseChinaDate(dateStr);
			}
			// 含中文，但非标准的时间性中文
			else if (StringUtil.hasChinese(dateStr)) {
				return null;
			}
			int size;
			boolean hasBlank = (dateStr.indexOf(" ") != -1 || dateStr.toUpperCase(Locale.ROOT).indexOf("T") >= 6);
			int splitCount;
			int startIndex;
			// 日期和时间的组合
			if (hasBlank) {
				dateStr = SPACE_PATTERN.matcher(dateStr).replaceFirst(" ");
				dateStr = ISO_T_PATTERN.matcher(dateStr).replaceFirst(" ");
				dateStr = padDateString(dateStr);
				// 时间段含冒号时逐段补前导零(如"8:5:9"→"08:05:09"):去除分隔符合并后,
				// 多个单位数时分秒组件仅靠原有的整体补一个零会错位(859→0859被误读成08:59)
				int tmpBlankIndex = dateStr.indexOf(" ");
				if (tmpBlankIndex != -1) {
					String timeSeg = dateStr.substring(tmpBlankIndex + 1);
					if (timeSeg.indexOf(":") != -1) {
						String[] timeParts = timeSeg.split(":");
						StringBuilder paddedTime = new StringBuilder();
						for (int t = 0; t < timeParts.length; t++) {
							String part = timeParts[t];
							String fraction = "";
							int dotIdx = part.indexOf(".");
							if (dotIdx > -1) {
								fraction = part.substring(dotIdx);
								part = part.substring(0, dotIdx);
							}
							if (part.length() == 1) {
								part = "0".concat(part);
							}
							paddedTime.append(part).append(fraction);
							if (t < timeParts.length - 1) {
								paddedTime.append(":");
							}
						}
						dateStr = dateStr.substring(0, tmpBlankIndex + 1).concat(paddedTime.toString());
					}
				}
				// update 2019-08-12 统一格式(去除掉日期中的符号变成全数字),支持jdk8日期
				// 时间部分不含小数秒且为1~5位奇数(如「20240105 304」)时补前导0，避免单位数小时导致格式判断错位；
				// 含小数秒(如「123030.123345321」)时的奇数位来自小数部分，7位及以上按高精度解释，补零会破坏格式匹配
				boolean hasFraction = dateStr.indexOf(".", dateStr.indexOf(" ")) != -1;
				dateStr = dateStr.replace("-", "").replace(".", "").replace(":", "").replace("/", "");
				int blankIndex = dateStr.indexOf(" ");
				int timeSize = dateStr.length() - blankIndex - 1;
				if (!hasFraction && timeSize < 6 && timeSize % 2 == 1) {
					dateStr = dateStr.substring(0, blankIndex + 1).concat("0")
							.concat(dateStr.substring(blankIndex + 1));
				}
				int preSize = dateStr.indexOf(" ");
				size = dateStr.length();
				if (size > 16) {
					dateStr = addZero(dateStr, size, 24);
					realDF = "yyyyMMdd HHmmssSSSSSSSSS";
					isLocalDateTime = true;
				} else if (size == 16) {
					if (preSize == 8) {
						dateStr = addZero(dateStr, size, 21);
						realDF = "yyyyMMdd HHmmssSSSSSS";
						isLocalDateTime = true;
					} else {
						dateStr = addZero(dateStr, size, 19);
						realDF = "yyMMdd HHmmssSSSSSS";
						isLocalDateTime = true;
					}
				} else if (size == 13) {
					if (preSize == 8) {
						realDF = "yyyyMMdd HHmm";
					} else {
						realDF = "yyMMdd HHmmss";
					}
				} else if (size == 11) {
					if (preSize == 8) {
						realDF = "yyyyMMdd HH";
					} else {
						realDF = "yyMMdd HHmm";
					}
				} else if (size == 9) {
					realDF = "yyMMdd HH";
				} else {
					realDF = "yyyyMMdd HHmmss";
				}
			} else {
				// 去除数字中带的,例如:201,512
				dateStr = dateStr.replace(",", "");
				size = dateStr.length();
				if (dateStr.indexOf(":") != -1) {
					if (dateStr.indexOf(".") != -1) {
						dateStr = addZero(dateStr, size, 18);
						realDF = "HH:mm:ss.SSSSSSSSS";
						isLocalTime = true;
					} else {
						// 按冒号数量判断时分/时分秒格式，用H/m/s兼容单位数小时、分钟、秒(如9:30、9:3:5)；
						// 冒号是字面锚点、H贪婪读到冒号为止，解析无歧义。本分支走SimpleDateFormat(解析宽度与字母个数无关)，
						// 与parseLocalDateTime(走DateTimeFormatter，HH/mm/ss严格要求两位)统一采用可变宽度写法
						realDF = (StringUtil.matchCnt(dateStr, ":") == 1) ? "H:m" : "H:m:s";
					}
				} else {
					dateStr = dateStr.replace("-", "/").replace(".", "/");
					splitCount = StringUtil.matchCnt(dateStr, "\\/");
					if (splitCount == 2) {
						startIndex = dateStr.indexOf("/");
						if (startIndex == 2) {
							realDF = "yy/MM/dd";
						} else {
							realDF = "yyyy/MM/dd";
						}
					} else if (splitCount == 1) {
						if (size > 5) {
							realDF = "yyyy/MM";
						} else {
							realDF = "yy/MM";
						}
					} else {
						if (size > 16) {
							dateStr = dateStr.substring(0, 8).concat(" ").concat(dateStr.substring(8, 14)).concat(".")
									.concat(addZero(dateStr.substring(14), 9));
							realDF = "yyyyMMdd HHmmss.SSSSSSSSS";
							isLocalDateTime = true;
						} else if (size == 15) {
							realDF = "yyyyMMdd HHmmss";
						} else if (size == 14) {
							realDF = "yyyyMMddHHmmss";
						} // 无空白纯数字13位是System.currentTimeMillis()对应的值
						else if (size == 13) {
							return new java.util.Date(Long.valueOf(dateStr));
						} else if (size == 12) {
							realDF = "yyMMddHHmmss";
						} else if (size == 10) {
							realDF = "yyyyMMddHH";
						} else if (size == 6) {
							realDF = "yyyyMM";
						} else if (size == 4) {
							realDF = "yyyy";
						} else {
							realDF = "yyyyMMdd";
						}
					}
				}
			}
			if (realDF == null) {
				realDF = hasBlank ? "yyyy-MM-dd HH:mm:ss" : "yyyy-MM-dd";
			}
		}
		// update 2026-9-9 针对高精度进行特殊处理
		// 复用FORMATTER_CACHE(避免每次ofPattern现场解析格式串,解析路径高频)
		if (isLocalTime) {
			LocalTime time = LocalTime.parse(dateStr, getFormatter(realDF, locale));
			return asDate(time);
		} else if (isLocalDateTime) {
			LocalDateTime localDateTime = LocalDateTime.parse(dateStr, getFormatter(realDF, locale));
			return asDate(localDateTime);
		}
		Date result = null;
		boolean hasException = false;
		Exception ex = null;
		// 通过异常模式进行一次容错处理
		try {
			result = getSdf(realDF, (locale == null) ? SqlToyConstants.getLocale() : locale).parse(dateStr);
		} catch (ParseException e) {
			hasException = true;
			ex = e;
		}
		// 在指定format情况下result==null，则将format置为null,通过自动解析方式获取具体的格式
		if (result == null && hasFmt) {
			Date autoResult = parseString(dateVar, null, locale);
			// 自动解析成功后按指定格式重新格式化再解析一次(保持与指定format路径一致的归一化行为)
			if (autoResult != null) {
				result = parseString(formatDate(autoResult, realDF));
			}
			if (result == null) {
				// 两级解析均失败:带原始值与format输出日志,便于定位(不再静默返回null)
				logger.warn("date parsing failed:value={}, the specified format={}, auto format matching also failed!",
						dateVar, realDF);
				if (hasException) {
					logger.error("parseString method execution failed", ex);
				}
			}
		}
		return result;
	}

	public static ZonedDateTime parseZonedDateTime(String dateVar) {
		if (dateVar == null) {
			return null;
		}
		// 含时区正则表达式匹配
		Matcher m = ZONED_TIME_PATTERN.matcher(dateVar);
		if (m.find()) {
			LocalDateTime baseDate = parseLocalDateTime(dateVar.substring(0, m.start()));
			// 基础时间部分解析失败则整体无法构成时区时间，返回null而非抛NPE
			if (baseDate == null) {
				return null;
			}
			// update 2026-10-9 提取偏差hour
			// 小写z归一为大写Z:ZONED_TIME_PATTERN的[Zz]放行小写z,
			// 而ZoneOffset.of仅认大写Z,原样传入抛DateTimeException(实测)
			String timeZone = m.group().replace("z", "Z");
			if (timeZone.contains("[") && timeZone.contains("]")) {
				// 时区，如Asia/Shanghai
				timeZone = timeZone.substring(timeZone.indexOf("[") + 1, timeZone.indexOf("]"));
				return ZonedDateTime.of(baseDate, ZoneId.of(timeZone));
			} // 补齐0，保障±08:00 六位长度
			else if (timeZone.length() == 5) {
				timeZone = timeZone.substring(0, 1).concat("0").concat(timeZone.substring(1));
			}
			return ZonedDateTime.of(baseDate, ZoneOffset.of(timeZone));
		}
		LocalDateTime baseDate = parseLocalDateTime(dateVar);
		return (baseDate == null) ? null : ZonedDateTime.of(baseDate, SqlToyConstants.getZoneId());
	}

	public static LocalDateTime parseLocalDateTime(String dateVar) {
		return parseLocalDateTime(dateVar, null);
	}

	public static LocalDateTime parseLocalDateTime(String dateVar, String dateFormat) {
		if (dateVar == null) {
			return null;
		}
		// update 2026-9-8 空白归一化:各类空白(含全角空格、不间断空格等非标准空白)统一压缩为单空格,容忍复制粘贴产生的不规范空格
		// 正则预编译(避免String.replaceAll每次隐式编译)
		String dateStr = BLANK_NORMALIZE_PATTERN.matcher(dateVar).replaceAll(" ").trim();
		if ("".equals(dateStr) || dateStr.toLowerCase(Locale.ROOT).equals("null")) {
			return null;
		}
		// 去除时区信息
		dateStr = removeZoneInfo(dateStr);
		String realDF = null;
		boolean isTime = false;
		boolean isDate = false;
		boolean hasFmt = false;
		if (dateFormat != null && !dateFormat.trim().equals("")) {
			realDF = dateFormat;
			hasFmt = true;
		} // 英文日期格式(2个以上字母)
		else if (StringUtil.matches(dateStr, "[a-zA-Z]{2}")) {
			return asLocalDateTime(parseEnglishDate(dateStr, null));
		} else {
			// 中文日期格式
			if (StringUtil.matches(dateStr, "[年月日时分秒]")) {
				dateStr = parseChinaDate(dateStr);
			} // 含中文，但非标准的时间性中文
			else if (StringUtil.hasChinese(dateStr)) {
				return null;
			}
			int size;
			boolean hasBlank = (dateStr.indexOf(" ") != -1 || dateStr.toUpperCase(Locale.ROOT).indexOf("T") >= 6);
			int splitCount;
			int startIndex;
			// 日期和时间的组合
			if (hasBlank) {
				dateStr = SPACE_PATTERN.matcher(dateStr).replaceFirst(" ");
				dateStr = ISO_T_PATTERN.matcher(dateStr).replaceFirst(" ");
				dateStr = padDateString(dateStr);
				// 时间段含冒号时逐段补前导零(如"8:5:9"→"08:05:09"):去除分隔符合并后,
				// 多个单位数时分秒组件仅靠原有的整体补一个零会错位(859→0859被误读成08:59)
				int tmpBlankIndex = dateStr.indexOf(" ");
				if (tmpBlankIndex != -1) {
					String timeSeg = dateStr.substring(tmpBlankIndex + 1);
					if (timeSeg.indexOf(":") != -1) {
						String[] timeParts = timeSeg.split(":");
						StringBuilder paddedTime = new StringBuilder();
						for (int t = 0; t < timeParts.length; t++) {
							String part = timeParts[t];
							String fraction = "";
							int dotIdx = part.indexOf(".");
							if (dotIdx > -1) {
								fraction = part.substring(dotIdx);
								part = part.substring(0, dotIdx);
							}
							if (part.length() == 1) {
								part = "0".concat(part);
							}
							paddedTime.append(part).append(fraction);
							if (t < timeParts.length - 1) {
								paddedTime.append(":");
							}
						}
						dateStr = dateStr.substring(0, tmpBlankIndex + 1).concat(paddedTime.toString());
					}
				}
				// update 2019-08-12 统一格式(去除掉日期中的符号变成全数字),支持jdk8日期
				// 时间部分不含小数秒且为1~5位奇数(如「20240105 304」)时补前导0，避免单位数小时导致格式判断错位；
				// 含小数秒(如「123030.123345321」)时的奇数位来自小数部分，7位及以上按高精度解释，补零会破坏格式匹配
				boolean hasFraction = dateStr.indexOf(".", dateStr.indexOf(" ")) != -1;
				dateStr = dateStr.replace("-", "").replace(".", "").replace(":", "").replace("/", "");
				int blankIndex = dateStr.indexOf(" ");
				int timeSize = dateStr.length() - blankIndex - 1;
				if (!hasFraction && timeSize < 6 && timeSize % 2 == 1) {
					dateStr = dateStr.substring(0, blankIndex + 1).concat("0")
							.concat(dateStr.substring(blankIndex + 1));
				}
				int preSize = dateStr.indexOf(" ");
				size = dateStr.length();
				if (size > 16) {
					dateStr = addZero(dateStr, size, 24);
					realDF = "yyyyMMdd HHmmssSSSSSSSSS";
				} else if (size == 16) {
					if (preSize == 8) {
						dateStr = addZero(dateStr, size, 21);
						realDF = "yyyyMMdd HHmmssSSSSSS";
					} else {
						dateStr = addZero(dateStr, size, 19);
						realDF = "yyMMdd HHmmssSSSSSS";
					}
				} else if (size == 13) {
					if (preSize == 8) {
						realDF = "yyyyMMdd HHmm";
					} else {
						realDF = "yyMMdd HHmmss";
					}
				} else if (size == 11) {
					if (preSize == 8) {
						realDF = "yyyyMMdd HH";
					} else {
						realDF = "yyMMdd HHmm";
					}
				} else if (size == 9) {
					realDF = "yyMMdd HH";
				} else {
					realDF = "yyyyMMdd HHmmss";
				}
			} else {
				// 去除数字中带的,例如:201,512
				dateStr = dateStr.replace(",", "");
				size = dateStr.length();
				if (dateStr.indexOf(":") != -1) {
					if (dateStr.indexOf(".") != -1) {
						dateStr = addZero(dateStr, size, 18);
						realDF = "HH:mm:ss.SSSSSSSSS";
					} else {
						// 按冒号数量判断时分/时分秒格式，用H/m/s兼容单位数小时、分钟、秒(如9:30、9:3:5，
						// DateTimeFormatter的HH/mm/ss严格要求两位，SimpleDateFormat路径则两者均可)
						realDF = (StringUtil.matchCnt(dateStr, ":") == 1) ? "H:m" : "H:m:s";
					}
					isTime = true;
				} else {
					dateStr = dateStr.replace("-", "/").replace(".", "/");
					splitCount = StringUtil.matchCnt(dateStr, "\\/");
					if (splitCount == 2) {
						startIndex = dateStr.indexOf("/");
						if (startIndex == 2) {
							realDF = "yy/MM/dd";
						} else {
							realDF = "yyyy/MM/dd";
						}
						isDate = true;
					} else if (splitCount == 1) {
						if (size > 5) {
							realDF = "yyyy/MM";
						} else {
							realDF = "yy/MM";
						}
						isDate = true;
					} else {
						if (size > 16) {
							realDF = "yyyyMMdd HHmmss.SSSSSSSSS";
							dateStr = dateStr.substring(0, 8).concat(" ").concat(dateStr.substring(8, 14)).concat(".")
									.concat(addZero(dateStr.substring(14), 9));
						} else if (size == 15) {
							realDF = "yyyyMMdd HHmmss";
						} else if (size == 14) {
							realDF = "yyyyMMddHHmmss";
						} // 无空白纯数字13位是System.currentTimeMillis()对应的值
						else if (size == 13) {
							return asLocalDateTime(new java.util.Date(Long.valueOf(dateStr)));
						} else if (size == 12) {
							realDF = "yyMMddHHmmss";
						} else if (size == 10) {
							realDF = "yyyyMMddHH";
						} else if (size == 6) {
							realDF = "yyyyMM";
							isDate = true;
						} else if (size == 4) {
							realDF = "yyyy";
							isDate = true;
						} else {
							realDF = "yyyyMMdd";
							isDate = true;
						}
					}
				}
			}
			if (realDF == null) {
				if (hasBlank) {
					realDF = "yyyy-MM-dd HH:mm:ss";
				} else {
					realDF = "yyyy-MM-dd";
					isDate = true;
				}
			}
		}
		LocalDateTime result = null;
		try {
			// update 2026-9-9 复用FORMATTER_CACHE(避免每次ofPattern现场解析格式串,解析路径高频)
			if (isTime) {
				LocalTime timeResult = LocalTime.parse(dateStr, getFormatter(realDF, SqlToyConstants.getLocale()));
				return LocalDateTime.of(LocalDate.now(SqlToyConstants.getZoneId()), timeResult);
			} else if (isDate) {
				// update 2026-9-14 复用线程内SDF缓存;new SimpleDateFormat(realDF)原用JVM默认
				// locale,与兄弟分支(:643/:649)的SqlToyConstants.getLocale()对齐
				Date dateResult = getSdf(realDF, SqlToyConstants.getLocale()).parse(dateStr);
				return asLocalDateTime(dateResult);
			}
			result = LocalDateTime.parse(dateStr, getFormatter(realDF, SqlToyConstants.getLocale()));
		} catch (Exception e) {
			// update 2026-11-10 修正实参与占位符错位:第一个占位符是date string、第二个是format
			logger.error("failed to parse the date string:[{}] with the format:[{}]", dateStr, realDF, e);
		}
		// 结果为null，格式不为null,通过自动格式匹配模式，进行一次补偿处理
		if (result == null && hasFmt) {
			result = parseLocalDateTime(dateStr, null);
			result = parseLocalDateTime(formatDate(result, realDF));
		}
		return result;
	}

	public static Date convertDateObject(Object dt) {
		return convertDateObject(dt, null, null);
	}

	public static LocalDateTime convertLocalDateTime(Object dt) {
		if (dt == null) {
			logger.warn("the date can not be null, please input correctly!");
			return null;
		}
		LocalDateTime result = null;
		if (dt instanceof String) {
			return parseLocalDateTime(dt.toString().trim());
		} // 为什么要new 一个，目的是避免前面日期对象变化导致后续转化后的也变化，所以这里是新建
		else if (dt instanceof java.util.Date) {
			return asLocalDateTime((Date) dt);
		} else if (dt instanceof java.time.LocalDate) {
			LocalDate localDate = (LocalDate) dt;
			result = LocalDateTime.of(localDate.getYear(), localDate.getMonthValue(), localDate.getDayOfMonth(), 0, 0,
					0);
			return result;
		} else if (dt instanceof java.time.LocalDateTime) {
			return (LocalDateTime) dt;
		} else if (dt instanceof java.time.OffsetDateTime) {
			return ((OffsetDateTime) dt).toLocalDateTime();
		} else if (dt instanceof java.time.ZonedDateTime) {
			return ((ZonedDateTime) dt).toLocalDateTime();
		} else if (dt instanceof java.lang.Number) {
			return parseLocalDateTime(dt.toString().trim());
		} else if (dt instanceof java.time.LocalTime) {
			result = LocalDateTime.of(LocalDate.now(SqlToyConstants.getZoneId()), (LocalTime) dt);
		}
		return result;
	}

	/**
	 * 日期对象类型转换
	 * 
	 * @param dt     日期对象，支持String、java.util.Date、LocalDate、LocalDateTime、ZonedDateTime、Number(13位视为毫秒值)等类型
	 * @param format dt为字符串时的日期格式，为null时自动识别
	 * @param locale 地区信息，为null时使用系统配置的默认区域
	 * @return 转换后的java.util.Date对象，dt为null时返回null
	 */
	public static Date convertDateObject(Object dt, String format, Locale locale) {
		if (dt == null) {
			logger.warn("the date can not be null, please input correctly!");
			return null;
		}
		Date result = null;
		if (dt instanceof String) {
			String dtStr = dt.toString().trim();
			if (dtStr.length() == 13 && NumberUtil.isInteger(dtStr)) {
				result = new java.util.Date(Long.valueOf(dtStr));
			} else {
				result = parseString(dtStr, format, locale);
			}
		} // update 2026-12-24 JDBC墙钟口径:java.sql.*按JVM默认时区渲染墙钟字段,换算为框架时区(java.util.Date)instant,
		// 否则直接取其毫秒再按框架时区解释会在default_zone≠JVM时区时错位;未配置default_zone时与原毫秒等价
		else if (dt instanceof java.sql.Timestamp) {
			result = asDate(((java.sql.Timestamp) dt).toLocalDateTime());
		} else if (dt instanceof java.sql.Time) {
			result = asDate(LocalDate.of(1970, 1, 1).atTime(((java.sql.Time) dt).toLocalTime()));
		} else if (dt instanceof java.sql.Date) {
			result = asDate(((java.sql.Date) dt).toLocalDate());
		} // 为什么要new 一个，目的是避免前面日期对象变化导致后续转化后的也变化，所以这里是新建
		else if (dt instanceof java.util.Date) {
			result = new java.util.Date(((java.util.Date) dt).getTime());
		} else if (dt instanceof java.time.LocalDate) {
			result = asDate((LocalDate) dt);
		} else if (dt instanceof java.time.LocalDateTime) {
			result = asDate((LocalDateTime) dt);
		} else if (dt instanceof java.time.OffsetDateTime) {
			result = asDate(((OffsetDateTime) dt).toLocalDateTime());
		} else if (dt instanceof java.time.ZonedDateTime) {
			result = asDate(((ZonedDateTime) dt).toLocalDateTime());
		} else if (dt instanceof java.lang.Number) {
			String dtStr = dt.toString().trim();
			// 13位表示毫秒数
			if (dtStr.length() != 13) {
				result = parseString(dtStr, format, locale);
			} else {
				result = new java.util.Date(((Number) dt).longValue());
			}
		} else if (dt instanceof java.time.LocalTime) {
			result = asDate((LocalTime) dt);
		} else if (dt instanceof java.time.OffsetTime) {
			result = asDate(((OffsetTime) dt).toLocalTime());
		} else {
			result = parseString(dt.toString().trim(), format, locale);
		}
		return result;
	}

	/**
	 * 格式化日期
	 * 
	 * @param dt     日期对象或日期字符串，支持Date、LocalDate、LocalDateTime、ZonedDateTime等类型
	 * @param format 目标格式，如yyyy-MM-dd
	 *               HH:mm:ss；也支持YY、YYYY、MM、DD等简化格式，为null时抛出IllegalArgumentException
	 * @return 格式化后的日期字符串，dt为null时返回null
	 */
	public static String formatDate(Object dt, String format) {
		return formatDate(dt, format, null);
	}

	// update 2026-9-8 DateTimeFormatter不可变线程安全,按format+locale缓存避免每次解析
	// 格式串(ofPattern解析开销显著,formatDate被SQL日志、格式化列等高频调用)
	private static final java.util.concurrent.ConcurrentHashMap<String, DateTimeFormatter> FORMATTER_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

	private static DateTimeFormatter getFormatter(String format, Locale locale) {
		// update 2026-9-9
		// locale兜底为默认Locale:DateTimeFormatter.ofPattern(pattern,null)抛NPE,
		// 与各处单参ofPattern(默认Locale)行为保持一致
		Locale realLocale = (locale == null) ? SqlToyConstants.getLocale() : locale;
		String key = format.concat("|").concat(realLocale.toString());
		return FORMATTER_CACHE.computeIfAbsent(key, k -> DateTimeFormatter.ofPattern(format, realLocale));
	}

	// update 2026-9-14 SimpleDateFormat非线程安全不能全局缓存(低精度解析/格式化路径
	// 刻意保留SDF的宽容语义,见formatDate:低精度用SimpleDateFormat兼容性强),改按线程
	// 缓存:每线程独立HashMap,线程内复用(消除逐次new SimpleDateFormat的格式串解析开销),
	// 键空间=使用中的格式串+locale组合(小且有限);线程池场景随线程存续,内存可控
	private static final ThreadLocal<java.util.HashMap<String, DateFormat>> SDF_CACHE = new ThreadLocal<java.util.HashMap<String, DateFormat>>() {
		@Override
		protected java.util.HashMap<String, DateFormat> initialValue() {
			return new java.util.HashMap<String, DateFormat>();
		}
	};

	/**
	 * 取线程内缓存的SimpleDateFormat(locale须已解析非null;SimpleDateFormat线程不安全,
	 * 每线程独立实例;parse失败会自行clear内部Calendar,复用安全)
	 */
	private static DateFormat getSdf(String format, Locale locale) {
		String key = format.concat("|").concat(locale.toString());
		DateFormat df = SDF_CACHE.get().get(key);
		if (df == null) {
			df = new SimpleDateFormat(format, locale);
			SDF_CACHE.get().put(key, df);
		}
		// update 2026-12-24 时区统一跟随框架配置(sqltoy.default_zone,未配置回退JVM默认):SDF构造时
		// 会捕获默认时区,缓存复用后须每次按当前getZoneId设置,避免与asLocalDate/asDate等转换口径不一致
		df.setTimeZone(TimeZone.getTimeZone(SqlToyConstants.getZoneId()));
		return df;
	}

	// update 2026-12-25 瞬时↔墙钟字段互转统一走遗留日历(GregorianCalendar)模型:JDBC驱动、java.sql取值
	// (valueOf/toLocal*)与SimpleDateFormat均按该模型解释时区首个转换点之前的偏移(如Asia/Shanghai在1901-01-01前
	// 按+08:00),java.time则按地方平时LMT(+08:05:43);两套规则混用会使1901年前的墙钟偏移5分43秒(2026-12-25真库实证)。
	// 时区首个转换点之后:非DST重叠时刻两套规则一致;DST重叠时刻遗留日历取后一偏移(与java.sql.valueOf/SDF一致,
	// java.time atZone取前一偏移,差一个DST量,如America/New_York回拨1小时)。按线程缓存(同SDF_CACHE思路),每次按当前getZoneId设置时区
	private static final ThreadLocal<GregorianCalendar> WALL_CALENDAR_CACHE = new ThreadLocal<GregorianCalendar>() {
		@Override
		protected GregorianCalendar initialValue() {
			return new GregorianCalendar();
		}
	};

	/**
	 * 取线程内缓存的遗留日历(时区=框架时区SqlToyConstants.getZoneId,字段已清空),供墙钟字段→瞬时换算
	 */
	private static GregorianCalendar getWallCalendar() {
		GregorianCalendar calendar = WALL_CALENDAR_CACHE.get();
		calendar.setTimeZone(TimeZone.getTimeZone(SqlToyConstants.getZoneId()));
		calendar.clear();
		return calendar;
	}

	/**
	 * 瞬时→墙钟字段:按框架时区的遗留日历解释(与java.sql取值、SimpleDateFormat同一模型)
	 */
	private static GregorianCalendar toWallCalendar(Date date) {
		GregorianCalendar calendar = getWallCalendar();
		calendar.setTime(date);
		return calendar;
	}

	public static String formatDate(Object dt, String format, Locale locale) {
		if (dt == null) {
			return null;
		}
		if (format == null) {
			throw new IllegalArgumentException("format for date formatting is null, please check!");
		}
		String fmtUpper = format.toUpperCase(Locale.ROOT);
		if ("YY".equals(fmtUpper)) {
			String year = Integer.toString(getYear(dt));
			return year.substring(year.length() - 2);
		}
		if ("YYYY".equals(fmtUpper)) {
			return Integer.toString(getYear(dt));
		}
		if ("MM".equals(fmtUpper)) {
			int month = getMonth(dt);
			return (month < 10 ? "0" : "").concat(Integer.toString(month));
		}
		if ("DD".equals(fmtUpper)) {
			int day = getDayOfMonth(dt);
			return (day < 10 ? "0" : "").concat(Integer.toString(day));
		}
		// java.time分支此前用ofPattern(format)取默认区域,导致locale参数被静默忽略
		// (如中文系统上LocalDateTime+ENGLISH输出"1月"),统一改为显式传入locale
		// locale为null时取sqltoy统一配置的默认区域(SqlToyConstants.defaultLocale未设置则跟随JVM默认区域)
		Locale patternLocale = (locale == null) ? SqlToyConstants.getLocale() : locale;
		if (dt instanceof LocalDateTime) {
			return getFormatter(format, patternLocale).format((LocalDateTime) dt);
		} else if (dt instanceof OffsetDateTime) {
			return getFormatter(format, patternLocale).format(((OffsetDateTime) dt).toLocalDateTime());
		} else if (dt instanceof ZonedDateTime) {
			return getFormatter(format, patternLocale).format(((ZonedDateTime) dt).toLocalDateTime());
		} else if (dt instanceof LocalTime) {
			return getFormatter(format, patternLocale).format((LocalTime) dt);
		} else if (dt instanceof LocalDate) {
			return getFormatter(format, patternLocale).format((LocalDate) dt);
		} else if (dt instanceof Time) {
			return getFormatter(format, patternLocale).format(((Time) dt).toLocalTime());
		}
		// 高精度时间用localDateTime、localTime
		if (locale == null && (fmtUpper.endsWith("SSS") || fmtUpper.endsWith(".S"))) {
			LocalDateTime result = convertLocalDateTime(dt);
			if (result == null) {
				return null;
			}
			// yyyy-MM-dd HH:mm:ss.SSS
			if (fmtUpper.startsWith("YY")) {
				return getFormatter(format, patternLocale).format(result);
			} else if (fmtUpper.startsWith("HH")) {
				return getFormatter(format, patternLocale).format(result.toLocalTime());
			}
		}
		// update 2026-9-14 低精度用SimpleDateFormat，兼容性强(复用线程内SDF缓存)
		DateFormat df = getSdf(format, (locale == null) ? SqlToyConstants.getLocale() : locale);
		Date tmp = convertDateObject(dt, null, locale);
		return (null == tmp) ? null : df.format(tmp);
	}

	/**
	 * 通过一个格式解析，再转化为另外一个格式
	 * 
	 * @param dt           日期对象或日期字符串
	 * @param format       dt所使用的日期格式
	 * @param targetFormat 转换输出的目标格式
	 * @param locale       地区信息，为null时使用系统配置的默认区域
	 * @return 按目标格式输出的日期字符串
	 */
	@Deprecated
	public static String formatDate(Object dt, String format, String targetFormat, Locale locale) {
		Date result = parse(dt, format, locale);
		return formatDate(result, targetFormat);
	}

	/**
	 * 获取当前以sql.date的日期
	 * 
	 * @param date 日期对象或日期字符串，为null时取当前日期
	 * @return 对应的java.sql.Date对象(仅保留年月日)
	 */
	public static java.sql.Date getSqlDate(Object date) {
		// update 2026-12-24 JDBC墙钟口径:java.sql.*按JVM默认时区渲染墙钟容器;解析/换算在框架时区(getZoneId),
		// 再经asSqlDate(valueOf,JVM默认时区)编码,未配置default_zone时与原结果等价
		if (date == null) {
			return asSqlDate(getDate());
		}
		if (date instanceof LocalDate) {
			return asSqlDate((LocalDate) date);
		}
		if (date instanceof LocalDateTime) {
			return asSqlDate(((LocalDateTime) date).toLocalDate());
		}
		if (date instanceof OffsetDateTime) {
			return asSqlDate(((OffsetDateTime) date).toLocalDate());
		}
		if (date instanceof ZonedDateTime) {
			return asSqlDate(((ZonedDateTime) date).toLocalDate());
		}
		Date parsed = convertDateObject(date);
		return parsed == null ? null : asSqlDate(asLocalDate(parsed));
	}

	public static java.sql.Timestamp getTimestamp(Object date) {
		// update 2026-12-24 JDBC墙钟口径:java.sql.Timestamp按JVM默认时区渲染墙钟容器;解析/换算在框架时区,
		// 再经Timestamp.valueOf(JVM默认时区)编码,未配置default_zone时与原结果等价
		if (date == null) {
			return Timestamp.valueOf(getDateTime());
		}
		if (date instanceof LocalDateTime) {
			return Timestamp.valueOf((LocalDateTime) date);
		}
		if (date instanceof OffsetDateTime) {
			return Timestamp.valueOf(((OffsetDateTime) date).toLocalDateTime());
		}
		if (date instanceof ZonedDateTime) {
			return Timestamp.valueOf(((ZonedDateTime) date).toLocalDateTime());
		}
		Date parsed = convertDateObject(date);
		return parsed == null ? null : Timestamp.valueOf(asLocalDateTime(parsed));
	}

	/**
	 * 获取当前操作系统的时间
	 * 
	 * @return 当前操作系统的时间
	 */
	public static Date getNowTime() {
		return Date.from(Instant.now());
	}

	public static LocalDate getDate() {
		return LocalDate.now(SqlToyConstants.getZoneId());
	}

	public static LocalDate getDate(Object date) {
		if (date == null) {
			return null;
		}
		if (date instanceof LocalDate) {
			return (LocalDate) date;
		} else if (date instanceof LocalDateTime) {
			return ((LocalDateTime) date).toLocalDate();
		} else if (date instanceof OffsetDateTime) {
			return ((OffsetDateTime) date).toLocalDate();
		} else if (date instanceof ZonedDateTime) {
			return ((ZonedDateTime) date).toLocalDate();
		}
		return asLocalDate(convertDateObject(date));
	}

	public static LocalDateTime getDateTime() {
		return LocalDateTime.now(SqlToyConstants.getZoneId());
	}

	public static LocalDateTime getDateTime(Object date) {
		if (date == null) {
			return null;
		}
		if (date instanceof LocalDateTime) {
			return (LocalDateTime) date;
		} else if (date instanceof OffsetDateTime) {
			return ((OffsetDateTime) date).toLocalDateTime();
		} else if (date instanceof ZonedDateTime) {
			return ((ZonedDateTime) date).toLocalDateTime();
		}
		return asLocalDateTime(convertDateObject(date));
	}

	public static LocalTime getTime() {
		return LocalTime.now(SqlToyConstants.getZoneId());
	}

	// Add millisecond
	public static Date addMilliSecond(Object dt, long millisecond) {
		Date result = convertDateObject(dt);
		if (result == null) {
			throw new IllegalArgumentException(
					"addMilliSecond: unrecognized date value [" + dt + "], please check the date format!");
		}
		if (millisecond != 0) {
			result.setTime(result.getTime() + millisecond);
		}
		return result;
	}

	public static Date addSecond(Object dt, double second) {
		Double millisecond = Double.valueOf(1000.0 * second);
		return addMilliSecond(dt, millisecond.longValue());
	}

	public static Date addMinute(Object dt, double minute) {
		Double millisecond = Double.valueOf(1000.0 * 60.0 * minute);
		return addMilliSecond(dt, millisecond.longValue());
	}

	public static Date addHour(Object dt, double hour) {
		Double millisecond = 1000.0 * 60.0 * 60.0 * hour;
		return addMilliSecond(dt, millisecond.longValue());
	}

	public static Date addDay(Object dt, double day) {
		Double millisecond = Double.valueOf(1000.0 * 60.0 * 60.0 * 24.0 * day);
		return addMilliSecond(dt, millisecond.longValue());
	}

	// add month
	public static Date addMonth(Object dt, int month) {
		LocalDateTime dateTime = getDateTime(convertDateObject(dt));
		LocalDateTime newDateTime = dateTime.plusMonths(month);
		return asDate(newDateTime);
	}

	public static Date addYear(Object dt, int year) {
		LocalDateTime dateTime = getDateTime(convertDateObject(dt));
		LocalDateTime newDateTime = dateTime.plusYears(year);
		return asDate(newDateTime);
	}

	public static int getYear(Object dateValue) {
		if (dateValue == null) {
			return LocalDate.now(SqlToyConstants.getZoneId()).getYear();
		}
		LocalDateTime dateTime = convertLocalDateTime(dateValue);
		if (dateTime == null) {
			throw new IllegalArgumentException(
					"getYear: unrecognized date value [" + dateValue + "], please check the date format!");
		}
		return dateTime.getYear();
	}

	public static int getMonth(Object dateValue) {
		if (dateValue == null) {
			return LocalDate.now(SqlToyConstants.getZoneId()).getMonthValue();
		}
		LocalDateTime dateTime = convertLocalDateTime(dateValue);
		if (dateTime == null) {
			throw new IllegalArgumentException(
					"getMonth: unrecognized date value [" + dateValue + "], please check the date format!");
		}
		return dateTime.getMonthValue();
	}

	/**
	 * @see getDayOfMonth(Object dateValue)
	 * @param dateValue 日期对象或日期字符串，为null时取当前日期
	 * @return 当月中的第几天(1~31)
	 */
	@Deprecated
	public static int getDay(Object dateValue) {
		return getDayOfMonth(dateValue);
	}

	/**
	 * 获取当月中的第几天(1~31)
	 * 
	 * @param dateValue 日期对象或日期字符串，为null时取当前日期
	 * @return 当月中的第几天，日期无法识别时抛出IllegalArgumentException
	 */
	public static int getDayOfMonth(Object dateValue) {
		if (dateValue == null) {
			return LocalDate.now(SqlToyConstants.getZoneId()).getDayOfMonth();
		}
		LocalDateTime dateTime = convertLocalDateTime(dateValue);
		if (dateTime == null) {
			throw new IllegalArgumentException(
					"getDayOfMonth: unrecognized date value [" + dateValue + "], please check the date format!");
		}
		return dateTime.getDayOfMonth();
	}

	/**
	 * 获取指定日期是星期几(from 1 (Monday) to 7 (Sunday))
	 * 
	 * @param dateValue 日期对象或日期字符串，为null时取当前日期
	 * @return 星期几，1表示周一，7表示周日
	 */
	public static int getDayOfWeek(Object dateValue) {
		if (dateValue == null) {
			return LocalDate.now(SqlToyConstants.getZoneId()).getDayOfWeek().getValue();
		}
		LocalDateTime dateTime = convertLocalDateTime(dateValue);
		if (dateTime == null) {
			throw new IllegalArgumentException(
					"getDayOfWeek: unrecognized date value [" + dateValue + "], please check the date format!");
		}
		return dateTime.getDayOfWeek().getValue();
	}

	/**
	 * 获取给定日期所在年的第几周(周一为一周第一天，包含1月1日的那一周为第1周，返回值从1开始)
	 * 
	 * @param dateValue 日期对象或日期字符串，为null时取当前日期
	 * @return 一年中的第几周
	 */
	public static int getWeekOfYear(Object dateValue) {
		// 默认使用当前日期
		LocalDate targetDate = LocalDate.now(SqlToyConstants.getZoneId());
		if (dateValue != null) {
			Date date = convertDateObject(dateValue);
			if (date != null) {
				targetDate = asLocalDate(date);
			}
		}
		// 中国习惯(ISO-8601)：周一为一周第一天，第一周至少有1天；显式指定规则，避免不同JDK的Locale数据差异
		WeekFields weekFields = WeekFields.of(DayOfWeek.MONDAY, 1);
		return targetDate.get(weekFields.weekOfYear());
	}

	/**
	 * 获取相隔两个时间的周数
	 * 
	 * @param floorDate 起始日期
	 * @param goalDate  目标日期
	 * @return 相隔的周数，保留1位小数(四舍五入)，goalDate晚于floorDate时为正数
	 */
	public static double getIntervalWeeks(Object floorDate, Object goalDate) {
		BigDecimal result = BigDecimal.valueOf(getIntervalHours(floorDate, goalDate) / (7 * 24));
		return result.setScale(1, RoundingMode.HALF_UP).doubleValue();
	}

	/**
	 * 获取两时间间隔的月数
	 * 
	 * @param floorDate 起始日期
	 * @param goalDate  目标日期
	 * @return 相隔的整月数，goalDate晚于floorDate时为正数，日期无法识别时抛出IllegalArgumentException
	 */
	public static int getIntervalMonths(Object floorDate, Object goalDate) {
		LocalDateTime date1 = convertLocalDateTime(goalDate);
		LocalDateTime date2 = convertLocalDateTime(floorDate);
		if (date1 == null || date2 == null) {
			throw new IllegalArgumentException("getIntervalMonths: unrecognized date value, floorDate=[" + floorDate
					+ "], goalDate=[" + goalDate + "], please check the date format!");
		}
		return date1.getYear() * 12 + date1.getMonthValue() - date2.getYear() * 12 - date2.getMonthValue();
	}

	/**
	 * 获取两时间间隔的整数年数
	 * 
	 * @param floorDate 起始日期
	 * @param goalDate  目标日期
	 * @return 相隔的整数年数，按年份差值计算(不足一年按0计)
	 */
	public static int getIntervalYears(Object floorDate, Object goalDate) {
		LocalDateTime date1 = convertLocalDateTime(goalDate);
		LocalDateTime date2 = convertLocalDateTime(floorDate);
		if (date1 == null || date2 == null) {
			throw new IllegalArgumentException("getIntervalYears: unrecognized date value, floorDate=[" + floorDate
					+ "], goalDate=[" + goalDate + "], please check the date format!");
		}
		return date1.getYear() - date2.getYear();
	}

	/**
	 * 获取两个时间间隔的天数
	 * 
	 * @param floorDate 起始日期
	 * @param goalDate  目标日期
	 * @return 相隔的天数，goalDate晚于floorDate时为正数，任一日期解析失败返回0
	 */
	public static int getIntervalDays(Object floorDate, Object goalDate) {
		LocalDate floor = asLocalDate(convertDateObject(floorDate));
		LocalDate goal = asLocalDate(convertDateObject(goalDate));
		if (floor == null || goal == null) {
			return 0;
		}
		return (int) ChronoUnit.DAYS.between(floor, goal);
	}

	/**
	 * 获取两个时间间隔的小时
	 * 
	 * @param floorDate 起始日期
	 * @param goalDate  目标日期
	 * @return 相隔的小时数，保留1位小数(四舍五入)
	 */
	public static double getIntervalHours(Object floorDate, Object goalDate) {
		BigDecimal result = BigDecimal
				.valueOf(Double.valueOf(getIntervalMillSeconds(floorDate, goalDate)) / (3600 * 1000));
		return result.setScale(1, RoundingMode.HALF_UP).doubleValue();
	}

	/**
	 * 获取两时间的间隔分钟
	 * 
	 * @param floorDate 起始日期
	 * @param goalDate  目标日期
	 * @return 相隔的分钟数，保留1位小数(四舍五入)
	 */
	public static double getIntervalMinutes(Object floorDate, Object goalDate) {
		BigDecimal result = BigDecimal
				.valueOf(Double.valueOf(getIntervalMillSeconds(floorDate, goalDate)) / (60 * 1000));
		return result.setScale(1, RoundingMode.HALF_UP).doubleValue();
	}

	/**
	 * 获取两时间间隔的秒数
	 * 
	 * @param floorDate 起始日期
	 * @param goalDate  目标日期
	 * @return 相隔的秒数
	 */
	public static double getIntervalSeconds(Object floorDate, Object goalDate) {
		return Double.valueOf(getIntervalMillSeconds(floorDate, goalDate)) / (1000);
	}

	/**
	 * 获取两时间间隔的毫秒数
	 * 
	 * @param floorDate 起始日期
	 * @param goalDate  目标日期
	 * @return 相隔的毫秒数(goalDate减floorDate)，日期无法识别时抛出IllegalArgumentException
	 */
	public static long getIntervalMillSeconds(Object floorDate, Object goalDate) {
		Date date1 = convertDateObject(goalDate);
		Date date2 = convertDateObject(floorDate);
		if (date1 == null || date2 == null) {
			throw new IllegalArgumentException("getIntervalMillSeconds: unrecognized date value, floorDate=["
					+ floorDate + "], goalDate=[" + goalDate + "], please check the date format!");
		}
		return date1.getTime() - date2.getTime();
	}

	/**
	 * 将日期转化为中文格式
	 * 
	 * @param dateValue 日期对象或日期字符串，字符串输入时按其精度决定输出粒度(如"2024-01"只输出年月)
	 * @return 中文格式日期字符串，如"2024年1月5日 10时30分0秒"，dateValue为null时返回null
	 */
	public static String format2China(Object dateValue) {
		Date date = convertDateObject(dateValue);
		if (null == date) {
			return null;
		}
		// update 2026-12-24 按框架时区(getZoneId)取年月日时分秒,与convertDateObject解析时区一致
		GregorianCalendar pointDate = new GregorianCalendar(TimeZone.getTimeZone(SqlToyConstants.getZoneId()));
		pointDate.setTime(date);
		StringBuilder result = new StringBuilder();
		// Date不携带输入精度(未指定部分被解析器填默认值,如"2024"与"2024-01-05 00:00:00"的Date相同)，
		// 字符串输入按其形态判断输出粒度：数值取自Date、粒度取自原串；日期时间对象输入按全量输出
		boolean withYear = true;
		boolean withMonth = true;
		boolean withDay = true;
		boolean withTime = true;
		if (dateValue instanceof String) {
			String tmpDate = (String) dateValue;
			if (StringUtil.matches(tmpDate, "[年月日时分秒]")) {
				// 中文日期：按年、月、日、时/分/秒字是否出现判断(字符串长度对中文会错位)
				withYear = tmpDate.indexOf("年") != -1;
				withMonth = tmpDate.indexOf("月") != -1;
				withDay = tmpDate.indexOf("日") != -1;
				withTime = tmpDate.indexOf("时") != -1 || tmpDate.indexOf("分") != -1 || tmpDate.indexOf("秒") != -1;
			} else if (StringUtil.matches(tmpDate, "[a-zA-Z]")) {
				// 英文日期：必然到日；出现"时:分"则含时间
				withTime = TIME_PATTERN.matcher(tmpDate).find();
			} else {
				// 数字日期：空白/冒号之前为日期段，有分隔符按组数(2024/1/5三组到日)、无分隔符按位数(8位到日)
				int blankIndex = tmpDate.indexOf(' ');
				int colonIndex = tmpDate.indexOf(':');
				int cutIndex = (blankIndex == -1) ? colonIndex
						: ((colonIndex == -1) ? blankIndex : Math.min(blankIndex, colonIndex));
				String dateSeg = (cutIndex == -1) ? tmpDate : tmpDate.substring(0, cutIndex);
				if (dateSeg.indexOf('-') != -1 || dateSeg.indexOf('/') != -1 || dateSeg.indexOf('.') != -1) {
					int partCount = dateSeg.split("[-/.]").length;
					withYear = partCount >= 1;
					withMonth = partCount >= 2;
					withDay = partCount >= 3;
				} else {
					withYear = dateSeg.length() >= 4;
					withMonth = dateSeg.length() >= 6;
					withDay = dateSeg.length() >= 8;
				}
				// 纯时间("12:30:45")日期段仅剩时间首位数字，不输出年月日；长数字(毫秒时间戳/含时间)含时间
				withTime = cutIndex != -1 || dateSeg.length() > 10;
			}
		}
		if (withYear) {
			result.append(pointDate.get(Calendar.YEAR) + "年");
		}
		if (withMonth) {
			result.append((pointDate.get(Calendar.MONTH) + 1) + "月");
		}
		if (withDay) {
			result.append(pointDate.get(Calendar.DAY_OF_MONTH) + "日");
		}
		if (withTime) {
			result.append(pointDate.get(Calendar.HOUR_OF_DAY) + "时");
			result.append(pointDate.get(Calendar.MINUTE) + "分");
			result.append(pointDate.get(Calendar.SECOND) + "秒");
		}
		return result.toString();
	}

	/**
	 * 转换中文日期为指定格式的英文日期形式
	 * 
	 * @param chinaDate 中文日期字符串，如"二〇二四年一月五日"、"二〇二四年一月五日十点三十分"
	 * @param format    目标日期格式，为null时返回转换后的英文日期字符串(横杠/冒号分隔)
	 * @return 转换后的英文格式日期字符串，chinaDate为空白时返回null
	 */
	public static String parseChinaDate(String chinaDate, String format) {
		if (StringUtil.isBlank(chinaDate)) {
			return null;
		}
		// 去除中文日期文字之间的空格
		String tmp = chinaDate.replaceAll("\\s+", "");
		// 处理十几的值:单趟逐段替换,避免replaceAll字符串替换的嵌套破坏
		// (如"十一月二十一日"中"二十一"包含"十一",先替换"十一"会把"二十一"破坏成"二11")
		Matcher matcher = MORE_TEN_PATTERN.matcher(tmp);
		// jre8: Matcher.appendReplacement 仅接受 StringBuffer,不能用 StringBuilder
		StringBuffer tenReplaced = new StringBuffer();
		while (matcher.find()) {
			String prefix = matcher.group(1);
			String trailing = matcher.group(2);
			// 单独的"十"交给后面的单字映射处理(十->10)
			if (prefix == null && trailing == null) {
				continue;
			}
			int value;
			if (prefix == null) {
				// 十X: 11-19
				value = 10 + CN_DIGITS.indexOf(trailing) + 1;
			} else if (trailing == null) {
				// X十: 20、30等
				value = (CN_DIGITS.indexOf(prefix) + 1) * 10;
			} else {
				// X十Y: 21-99
				value = (CN_DIGITS.indexOf(prefix) + 1) * 10 + CN_DIGITS.indexOf(trailing) + 1;
			}
			matcher.appendReplacement(tenReplaced, Integer.toString(value));
		}
		matcher.appendTail(tenReplaced);
		tmp = tenReplaced.toString();

		for (int i = 0; i < CHINA_DATE_KEYS.length; i++) {
			// CHINA_DATE_KEYS均为字面量:用String.replace避免每次隐式编译正则,
			// 同时规避替换串中$/\被当特殊字符处理
			tmp = tmp.replace(CHINA_DATE_KEYS[i], CHINA_DATE_KEY_MAP[i]);
		}
		tmp = tmp.replace("整", "").trim();
		if (tmp.endsWith("-") || tmp.endsWith(":")) {
			tmp = tmp.substring(0, tmp.length() - 1);
		}
		if (StringUtil.isBlank(format)) {
			return tmp.toString();
		}
		return formatDate(tmp, format);
	}

	/**
	 * 转换中文日期为英文格式
	 * 
	 * @param chinaDate 中文日期字符串，如"二〇二四年一月五日"
	 * @return 转换后的yyyy-MM-dd形式日期字符串，chinaDate为空白时返回null
	 */
	public static String parseChinaDate(String chinaDate) {
		return parseChinaDate(chinaDate, null);
	}

	/**
	 * 获取月份的第一天
	 * 
	 * @param objectDate 日期对象或日期字符串
	 * @return 当月第一天的日期(0时0分0秒)，objectDate为null时返回null
	 */
	public static Date firstDayOfMonth(Object objectDate) {
		Date date = convertDateObject(objectDate);
		if (null == date) {
			return null;
		}
		String tmp = formatDate(date, FORMAT.DATE_HORIZONTAL);
		return parse(tmp, FORMAT.YEAR_MONTH);
	}

	/**
	 * 获取月份的最后一天
	 * 
	 * @param objectDate 日期对象或日期字符串
	 * @return 当月最后一天的日期(0时0分0秒)，objectDate为null时返回null
	 */
	public static Date lastDayOfMonth(Object objectDate) {
		Date date = convertDateObject(objectDate);
		if (null == date) {
			return null;
		}
		String tmp = formatDate(date, FORMAT.DATE_HORIZONTAL);
		Date result = parse(tmp, FORMAT.YEAR_MONTH);
		result = addMonth(result, 1);
		result = addDay(result, -1);
		return result;
	}

	/**
	 * 获取季度的第一天
	 *
	 * @param objectDate 日期对象或日期字符串
	 * @return 当季第一天(0时0分0秒)，objectDate为null时返回null
	 */
	public static Date firstDayOfQuarter(Object objectDate) {
		Date date = convertDateObject(objectDate);
		if (null == date) {
			return null;
		}
		int year = getYear(date);
		// 季度首月(1/4/7/10):getMonth为1~12
		int quarterFirstMonth = ((getMonth(date) - 1) / 3) * 3 + 1;
		String tmp = year + "-" + (quarterFirstMonth < 10 ? "0" + quarterFirstMonth : String.valueOf(quarterFirstMonth));
		return parse(tmp, FORMAT.YEAR_MONTH);
	}

	/**
	 * 获取季度的最后一天
	 *
	 * @param objectDate 日期对象或日期字符串
	 * @return 当季最后一天(0时0分0秒)，objectDate为null时返回null
	 */
	public static Date lastDayOfQuarter(Object objectDate) {
		Date date = convertDateObject(objectDate);
		if (null == date) {
			return null;
		}
		// 季度首日加3个月到下一季度首日,再减1天即当季末日(同lastDayOfMonth口径)
		Date result = firstDayOfQuarter(date);
		result = addMonth(result, 3);
		result = addDay(result, -1);
		return result;
	}

	/**
	 * 两日期差值(带符号):end - start,与 sqltoy 三参datediff/timestampdiff(d2-d1)同向同口径。
	 * MONTHS/YEARS 按日历分量差((年2-年1)*12+月2-月1 / 年2-年1,与DateDiff一致,非完整单位);
	 * DAYS 按自然天(日期部分);HOURS/MINUTES/SECONDS/MILLISECONDS 按完整时刻;start/end 任一null返回0。
	 * 时区统一用框架配置时区(SqlToyConstants.getZoneId(),未配置sqltoy.default_zone时回退JVM默认),
	 * 与 convertDateObject 解析、asLocalDate/asLocalDateTime 输出及DateUtil各转换口径一致。
	 *
	 * @param startDate 起(减数)
	 * @param endDate   止(被减数)
	 * @param unit      差值单位,null默认DAYS
	 * @return end-start 的整数差(可为负)
	 */
	public static long between(Object startDate, Object endDate, TimeUnit unit) {
		Date start = convertDateObject(startDate);
		Date end = convertDateObject(endDate);
		if (start == null || end == null) {
			return 0L;
		}
		// update 2026-12-25 瞬时→墙钟经遗留日历(见getWallCalendar),1901年前的差值口径与JDBC取值一致
		LocalDateTime s = asLocalDateTime(start);
		LocalDateTime e = asLocalDateTime(end);
		TimeUnit u = (unit == null) ? TimeUnit.DAYS : unit;
		switch (u) {
		case MONTHS:
			// 日历分量差,与DateDiff的YEAR/MONTH口径一致(2026-01-15→2026-02-10=1,非完整月0)
			return (e.getYear() - s.getYear()) * 12L + (e.getMonthValue() - s.getMonthValue());
		case YEARS:
			return e.getYear() - s.getYear();
		case HOURS:
			return ChronoUnit.HOURS.between(s, e);
		case MINUTES:
			return ChronoUnit.MINUTES.between(s, e);
		case SECONDS:
			return ChronoUnit.SECONDS.between(s, e);
		case MILLISECONDS:
			return ChronoUnit.MILLIS.between(s, e);
		case DAYS:
		default:
			return ChronoUnit.DAYS.between(s.toLocalDate(), e.toLocalDate());
		}
	}

	public static Date asDate(LocalDate localDate) {
		if (localDate == null) {
			return null;
		}
		// update 2026-12-25 墙钟→瞬时经遗留日历(见getWallCalendar),不再用java.time的atZone
		GregorianCalendar calendar = getWallCalendar();
		calendar.set(localDate.getYear(), localDate.getMonthValue() - 1, localDate.getDayOfMonth(), 0, 0, 0);
		return new Date(calendar.getTimeInMillis());
	}

	public static java.sql.Date asSqlDate(LocalDate localDate) {
		if (localDate == null) {
			return null;
		}
		// update 2026-12-24 JDBC墙钟口径:java.sql.Date按JVM默认时区编码墙钟字段(驱动按同一时区渲染),未配置时零变化
		return java.sql.Date.valueOf(localDate);
	}

	public static Date asDate(LocalTime localTime) {
		if (localTime == null) {
			return null;
		}
		LocalDateTime localDateTime = LocalDateTime.of(LocalDate.now(SqlToyConstants.getZoneId()), localTime);
		return asDate(localDateTime);
	}

	public static Time asTime(LocalTime localTime) {
		if (localTime == null) {
			return null;
		}
		// update 2026-12-24 JDBC墙钟口径:java.sql.Time按JVM默认时区编码墙钟字段,未配置时零变化
		return java.sql.Time.valueOf(localTime);
	}

	public static Date asDate(LocalDateTime localDateTime) {
		if (localDateTime == null) {
			return null;
		}
		// update 2026-12-25 墙钟→瞬时经遗留日历(见getWallCalendar),不再用java.time的atZone;
		// 纳秒截断为毫秒(与原Date.from(instant)一致)
		GregorianCalendar calendar = getWallCalendar();
		calendar.set(localDateTime.getYear(), localDateTime.getMonthValue() - 1, localDateTime.getDayOfMonth(),
				localDateTime.getHour(), localDateTime.getMinute(), localDateTime.getSecond());
		return new Date(calendar.getTimeInMillis() + localDateTime.getNano() / 1000000);
	}

	/**
	 * update 2026-12-25 墙钟→瞬时(保留纳秒精度):遗留日历取秒级瞬时后挂回原纳秒,
	 * 供ZonedDateTime/OffsetDateTime等java.time目标映射使用,避免经asDate(java.util.Date)
	 * 的毫秒截断丢失亚毫秒精度。现代日期与java.time atZone逐纳秒一致;1901年前/DST重叠
	 * 时刻按遗留日历口径(见getWallCalendar)。
	 *
	 * @param localDateTime 墙钟字段,可null
	 * @return 对应瞬时(纳秒精度),入参null时返回null
	 */
	public static Instant asInstant(LocalDateTime localDateTime) {
		if (localDateTime == null) {
			return null;
		}
		GregorianCalendar calendar = getWallCalendar();
		calendar.set(localDateTime.getYear(), localDateTime.getMonthValue() - 1, localDateTime.getDayOfMonth(),
				localDateTime.getHour(), localDateTime.getMinute(), localDateTime.getSecond());
		// clear后MILLISECOND=0,getTimeInMillis为1000整数倍(含1970年前负值),整除精确
		return Instant.ofEpochSecond(calendar.getTimeInMillis() / 1000, localDateTime.getNano());
	}

	public static LocalDate asLocalDate(Date date) {
		if (date == null) {
			return null;
		}
		// update 2026-12-24 JDBC墙钟口径:java.sql.*按其JVM默认时区墙钟字段还原,不用getZoneId二次换算毫秒
		if (date instanceof java.sql.Timestamp) {
			return ((java.sql.Timestamp) date).toLocalDateTime().toLocalDate();
		}
		if (date instanceof java.sql.Time) {
			return LocalDate.of(1970, 1, 1);
		}
		if (date instanceof java.sql.Date) {
			return ((java.sql.Date) date).toLocalDate();
		}
		// update 2026-12-25 瞬时→墙钟经遗留日历(见getWallCalendar),不再用java.time的atZone
		GregorianCalendar calendar = toWallCalendar(date);
		return LocalDate.of(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1,
				calendar.get(Calendar.DAY_OF_MONTH));
	}

	public static LocalTime asLocalTime(Date date) {
		if (date == null) {
			return null;
		}
		if (date instanceof java.sql.Timestamp) {
			return ((java.sql.Timestamp) date).toLocalDateTime().toLocalTime();
		}
		if (date instanceof java.sql.Time) {
			return ((java.sql.Time) date).toLocalTime();
		}
		if (date instanceof java.sql.Date) {
			return LocalTime.MIDNIGHT;
		}
		// update 2026-12-25 瞬时→墙钟经遗留日历(见getWallCalendar),不再用java.time的atZone
		GregorianCalendar calendar = toWallCalendar(date);
		return LocalTime.of(calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE),
				calendar.get(Calendar.SECOND), calendar.get(Calendar.MILLISECOND) * 1000000);
	}

	public static LocalDateTime asLocalDateTime(Date date) {
		if (date == null) {
			return null;
		}
		if (date instanceof java.sql.Timestamp) {
			return ((java.sql.Timestamp) date).toLocalDateTime();
		}
		if (date instanceof java.sql.Time) {
			return LocalDateTime.of(LocalDate.of(1970, 1, 1), ((java.sql.Time) date).toLocalTime());
		}
		if (date instanceof java.sql.Date) {
			return ((java.sql.Date) date).toLocalDate().atStartOfDay();
		}
		// update 2026-12-25 瞬时→墙钟经遗留日历(见getWallCalendar),不再用java.time的atZone
		GregorianCalendar calendar = toWallCalendar(date);
		return LocalDateTime.of(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH) + 1,
				calendar.get(Calendar.DAY_OF_MONTH), calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE),
				calendar.get(Calendar.SECOND), calendar.get(Calendar.MILLISECOND) * 1000000);
	}

	/**
	 * 处理英文日期字符串，转化为日期类型
	 * 
	 * @param dateStr 英文日期字符串，如"Aug 18 2026"、"Mon Aug 18 10:30:00 CST
	 *                2026"、"18-Aug-2026"
	 * @param locale  地区信息，为null时按Locale.ENGLISH解析
	 * @return 解析后的日期对象，所有候选格式均解析失败返回null
	 */
	private static Date parseEnglishDate(String dateStr, Locale locale) {
		// 统一格式,替换逗号、点号和横杠为空白(支持18-Aug-2026、Aug-18-2026等横杠分隔形式)
		dateStr = dateStr.replace(",", " ");
		dateStr = dateStr.replace(". ", " ");
		dateStr = dateStr.replace("-", " ");
		// 压缩连续空白，避免逗号替换后出现双空格导致格式匹配失败
		dateStr = dateStr.replaceAll("\\s+", " ");
		// 替换时间格式中可能存在的点号
		Matcher dotMatcher = TIME_DOT_PATTERN.matcher(dateStr);
		List<Integer> indexList = new ArrayList<>();
		while (dotMatcher.find()) {
			indexList.add(dotMatcher.start() + 1);
		}
		if (!indexList.isEmpty()) {
			StringBuilder stringBuilder = new StringBuilder(dateStr);
			for (int index : indexList) {
				stringBuilder.deleteCharAt(index);
				stringBuilder.insert(index, ":");
			}
			dateStr = stringBuilder.toString();
		}
		for (int i = 0; i < MONTH_ENGLISH_PATTERNS.length; i++) {
			dateStr = MONTH_ENGLISH_PATTERNS[i].matcher(dateStr).replaceFirst(MONTH_ENGLISH_NAKE[i]);
		}
		// 统一九月的英文
		dateStr = SEPT_PATTERN.matcher(dateStr).replaceFirst("Sep ");
		// 统一星期2、星期4的英文(Thurs优先于Thur，否则Thurs无法命中)
		dateStr = THURS_PATTERN.matcher(dateStr).replaceFirst("Thu ");
		dateStr = THUR_PATTERN.matcher(dateStr).replaceFirst("Thu ");
		dateStr = TUES_PATTERN.matcher(dateStr).replaceFirst("Tue ");
		for (int i = 0; i < WEEK_ENGLISH_PATTERNS.length; i++) {
			dateStr = WEEK_ENGLISH_PATTERNS[i].matcher(dateStr).replaceFirst(WEEK_ENGLISH_NAKE[i]);
		}
		// 首位补空格，便于匹配
		dateStr = " ".concat(dateStr);
		Matcher daythMatcher = DAYTH_PATTERN.matcher(dateStr);
		while (daythMatcher.find()) {
			String groupString = daythMatcher.group();
			groupString = groupString.substring(0, groupString.length() - 3);
			dateStr = dateStr.substring(0, daythMatcher.start()).concat(groupString)
					.concat(dateStr.substring(daythMatcher.end() - 1));
			break;
		}

		// 规整将月在前
		int monthIndex = StringUtil.matchIndex(dateStr, MONTH_PATTERN);
		int dayIndex = StringUtil.matchIndex(dateStr, DAY_PATTERN);
		if (monthIndex != 1 && dayIndex != -1 && dayIndex < monthIndex) {
			Matcher dayMatcher = DAY_PATTERN.matcher(dateStr);
			String dayStr = "";
			while (dayMatcher.find()) {
				dateStr = dateStr.substring(0, dayMatcher.start()).concat(dateStr.substring(dayMatcher.end() - 1));
				dayStr = dayMatcher.group().trim();
				break;
			}
			Matcher mothMatcher = MONTH_PATTERN.matcher(dateStr);
			while (mothMatcher.find()) {
				dateStr = dateStr.substring(0, mothMatcher.end()).concat(dayStr)
						.concat(dateStr.substring(mothMatcher.end() - 1));
				break;
			}
		}
		// 是否存在week
		boolean hasWeek = StringUtil.matches(dateStr, WEEK_PATTERN);
		dateStr = dateStr.trim();
		Iterator<String> formatIter;
		if (StringUtil.matches(dateStr, TIME_PATTERN)) {
			if (hasWeek) {
				formatIter = DEFAULT_WEEK_TIME_PATTERNS.iterator();
			} else {
				formatIter = DEFAULT_TIME_PATTERNS.iterator();
			}
		} else {
			if (hasWeek) {
				formatIter = DEFAULT_WEEK_DAY_PATTERNS.iterator();
			} else {
				formatIter = DEFAULT_DAY_PATTERNS.iterator();
			}
		}
		Date result = null;
		String format;
		// update 2026-9-14 复用线程内SDF缓存(每次调用new一个parser实例+applyPattern轮换,
		// 现按格式串取缓存实例);ENGLISH默认保持(自动匹配面向标准数字格式,不受配置locale影响)
		Locale realLocale = (locale == null) ? Locale.ENGLISH : locale;
		while (formatIter.hasNext()) {
			format = formatIter.next();
			try {
				result = getSdf(format, realLocale).parse(dateStr);
				if (result != null) {
					break;
				}
			} catch (ParseException pe) {
			}
		}
		return result;
	}

	/**
	 * 判断是否有纳秒，并处理优化实际精度
	 * 
	 * @param nanoTime 纳秒部分数值(0~999999999)
	 * @return 以点号开头的小数部分字符串；纳秒为0返回空字符串，后6位为0时保留3位毫秒，后3位为0时保留6位微秒
	 */
	public static String processNano(int nanoTime) {
		// 纳秒为零，则到秒级
		if (nanoTime == 0) {
			return "";
		}
		String nanoStr = StringUtil.addLeftZero2Len("" + nanoTime, 9);
		// 后6位全为零，则为毫秒
		if (nanoStr.endsWith("000000")) {
			nanoStr = nanoStr.substring(0, 3);
		} // 后3位全为零,则为微秒
		else if (nanoStr.endsWith("000")) {
			nanoStr = nanoStr.substring(0, 6);
		}
		return "." + nanoStr;
	}

	private static String addZero(String timeStr, int toLength) {
		return addZero(timeStr, timeStr.length(), toLength);
	}

	/**
	 * 快速补充零
	 *
	 * @param timeStr  原始数字字符串
	 * @param size     当前字符串长度
	 * @param toLength 目标长度
	 * @return 末尾补零至目标长度的字符串，长度已不小于目标长度时原样返回
	 */
	private static String addZero(String timeStr, int size, int toLength) {
		int addSize = toLength - size;
		if (addSize <= 0) {
			return timeStr;
		}
		StringBuilder sb = new StringBuilder(timeStr);
		for (int i = 0; i < addSize; i++) {
			sb.append('0');
		}
		return sb.toString();
	}

	/**
	 * 给日期月和日一位数字补零
	 * 
	 * @param dateStr 日期时间字符串，日期分隔符可为-、/、.
	 * @return 月和日补零后的字符串，如"2024/1/5"补为"2024/01/05"
	 */
	private static String padDateString(String dateStr) {
		Matcher matcher = DATE_PATTERN.matcher(dateStr);
		// jre8: Matcher.appendReplacement 仅接受 StringBuffer,不能用 StringBuilder
		StringBuffer sb = new StringBuffer();
		while (matcher.find()) {
			if (matcher.group(2) != null) {
				matcher.appendReplacement(sb, "$1-0$2");
			} else {
				matcher.appendReplacement(sb, "-0$3");
			}
		}
		matcher.appendTail(sb);
		return sb.toString();
	}
}
