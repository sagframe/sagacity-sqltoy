package org.sagacity.sqltoy.utils;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.sagacity.sqltoy.config.SqlResourceScanner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 文件处理工具类
 * @author zhongxuchen
 * @version v1.0,Date:2008-11-07
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class FileUtil {
	/**
	 * 定义全局日志
	 */
	private final static Logger logger = LoggerFactory.getLogger(FileUtil.class);
	private static final boolean IS_WINDOWS = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");

	private FileUtil() {
	}

	/**
	 * 将文件转到OutputStream
	 * 
	 * @param out
	 * @param fileName
	 */
	public static void putFileInOutStream(OutputStream out, Object fileName) {
		if (fileName == null || out == null) {
			throw new IllegalArgumentException("fileName and out can not be null!");
		}
		File outFile = null;
		if (fileName instanceof String) {
			outFile = new File((String) fileName);
		} else if (fileName instanceof File) {
			outFile = (File) fileName;
		} else {
			throw new IllegalArgumentException("illegal fileName argument type, only String and File are supported!");
		}
		FileInputStream fileIn = null;
		if (outFile.exists()) {
			try {
				fileIn = new FileInputStream(outFile);
				byte[] buffer = new byte[1024];
				int length;
				while ((length = fileIn.read(buffer)) != -1) {
					out.write(buffer, 0, length);
				}
				out.flush();
			} catch (Exception e) {
				logger.error("putFileInOutStream method execution failed", e);
			} finally {
				IOUtil.closeQuietly(out, fileIn);
			}
		}
	}

	/**
	 * update 2026-9-14 将流保存为文件
	 * 
	 * @param is
	 * @param fileName
	 * @return true表示写入成功;false表示失败(磁盘/权限/目录等异常,已记录日志);原返回void时写入失败仅记日志,调用方无从得知数据未落盘(磁盘满静默丢数据),改为返回boolean与同类delFile/copyFile返回语义一致,且不改变"不抛异常"的既有契约
	 */
	public static boolean putInputStreamToFile(InputStream is, String fileName) {
		FileOutputStream fos = null;
		try {
			File writeFile = new File(fileName);
			createFolder(writeFile.getParent());
			fos = new FileOutputStream(writeFile);
			byte[] buffer = new byte[1024];
			int length;
			while ((length = is.read(buffer)) != -1) {
				fos.write(buffer, 0, length);
			}
			fos.flush();
			return true;
		} catch (Exception e) {
			logger.error("putInputStreamToFile method execution failed", e);
			return false;
		} finally {
			IOUtil.closeQuietly(fos, is);
		}
	}

	/**
	 * 将文件转换为流
	 * 
	 * @param fileName
	 * @return
	 * @throws Exception
	 */
	public static InputStream putFileToInputStream(String fileName) throws Exception {
		return new FileInputStream(new File(fileName));
	}

	/**
	 * 将字节数组保存为文件
	 * 
	 * @param bytes
	 * @param fileName
	 * @return true表示写入成功;false表示失败(已记录日志),语义同putInputStreamToFile
	 */
	public static boolean putBytesToFile(byte[] bytes, String fileName) {
		FileOutputStream fos = null;
		try {
			File writeFile = new File(fileName);
			createFolder(writeFile.getParent());
			fos = new FileOutputStream(writeFile);
			fos.write(bytes);
			fos.flush();
			return true;
		} catch (Exception e) {
			logger.error("putBytesToFile method execution failed", e);
			return false;
		} finally {
			IOUtil.closeQuietly(fos);
		}
	}

	/**
	 * 将文件读到字符串中
	 * 
	 * @param file
	 * @param charset
	 * @return
	 * @throws IOException
	 */
	public static String readFileAsStr(File file, String charset) throws IOException {
		byte[] fileBytes = readAsBytes(file);
		if (fileBytes == null) {
			return null;
		}
		Charset cs = StringUtil.isNotBlank(charset) ? Charset.forName(charset) : StandardCharsets.UTF_8;
		return new String(fileBytes, cs);
	}

	/**
	 * 读取文件存为字符串
	 * 
	 * @param file
	 * @param charset
	 * @return
	 */
	public static String readFileAsStr(Object file, String charset) {
		return IOUtil.inputStreamToStr(getFileInputStream(file), charset);
	}

	/**
	 * 转换InputStream为String
	 * 
	 * @param is
	 * @param encoding
	 * @return
	 */
	public static String inputStreamToStr(InputStream is, String encoding) {
		return IOUtil.inputStreamToStr(is, encoding);
	}

	public static String readLineAsStr(File file, String charset) {
		if (file == null || !file.exists() || !file.isFile()) {
			return null;
		}
		Charset cs = StringUtil.isNotBlank(charset) ? Charset.forName(charset) : StandardCharsets.UTF_8;
		final String lineSep = System.lineSeparator();
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), cs))) {
			StringBuilder result = new StringBuilder();
			String line;
			boolean firstLine = true;
			while ((line = reader.readLine()) != null) {
				if (!firstLine) {
					result.append(lineSep);
				}
				result.append(line);
				firstLine = false;
			}
			return result.toString();
		} catch (Exception e) {
			logger.error("failed to read the file: {}", e.getMessage(), e);
			return null;
		}
	}

	/**
	 * 获得指定路径的文件
	 * 
	 * @param file 文件路径like:classpath:xxx.xml或xxx.xml
	 * @return
	 */
	public static InputStream getFileInputStream(Object file) {
		if (file == null) {
			return null;
		}
		try {
			if (file instanceof InputStream) {
				return (InputStream) file;
			}
			if (file instanceof File) {
				return new FileInputStream((File) file);
			}
			String realFile = (String) file;
			// 文件路径
			if (new File(realFile).exists()) {
				return new FileInputStream(realFile);
			}
			if (StringUtil.indexOfIgnoreCase(realFile.trim(), "classpath:") == 0) {
				realFile = realFile.trim().substring(10).trim();
			}
			if (!realFile.isEmpty() && realFile.startsWith("/")) {
				realFile = realFile.substring(1);
			}
			InputStream result = Thread.currentThread().getContextClassLoader().getResourceAsStream(realFile);
			if (result == null) {
				try {
					Enumeration<URL> urls = Thread.currentThread().getContextClassLoader().getResources(realFile);
					URL url;
					while (urls.hasMoreElements()) {
						url = urls.nextElement();
						// 按 URL 开流:getFile() 是百分号编码且可能带 query 的 URL 路径,不是文件系统路径,
						// 含空格/中文/[]/# 的名喂 FileInputStream 必然失败,jar 与嵌套 jar 的 URL 更不是文件路径
						result = openUrlStream(url);
						if (result != null) {
							break;
						}
					}
				} catch (Exception e) {
					logger.error("getFileInputStream method execution failed", e);
				}
			}
			return result;
		} catch (FileNotFoundException fn) {
			logger.error("getFileInputStream method execution failed", fn);
		}
		return null;
	}

	/**
	 * 按 URL 开流,缓存策略与 SqlXMLConfigParse.openUrlStream 一致:嵌套 jar(Spring Boot)的 JarFile
	 * 由加载器缓存共享,禁用缓存会让流关闭时连带关闭共享 JarFile、后续读取报 zip file closed;
	 * 普通 jar 禁用缓存安全释放句柄(Windows 热部署/临时目录清理不锁定 jar)
	 */
	private static InputStream openUrlStream(URL url) throws IOException {
		URLConnection connection = url.openConnection();
		if (!SqlResourceScanner.isNestedJarUrl(url)) {
			connection.setUseCaches(false);
		}
		return connection.getInputStream();
	}

	/**
	 * 判断文件是否存在
	 * 
	 * @param file
	 * @return
	 * @throws IOException
	 */
	public static boolean existFile(Object file) throws IOException {
		if (file == null) {
			return false;
		}
		if (file instanceof InputStream) {
			return true;
		} else if (file instanceof File) {
			return ((File) file).exists();
		}
		String realFile = (String) file;
		// 文件路径
		if (new File(realFile).exists()) {
			return true;
		}
		InputStream result = null;
		try {
			if (StringUtil.indexOfIgnoreCase(realFile.trim(), "classpath:") == 0) {
				realFile = realFile.trim().substring(10).trim();
			}
			if (!realFile.isEmpty() && realFile.startsWith("/")) {
				realFile = realFile.substring(1);
			}
			result = Thread.currentThread().getContextClassLoader().getResourceAsStream(realFile);
			if (result == null) {
				Enumeration<URL> urls = Thread.currentThread().getContextClassLoader().getResources(realFile);
				URL url;
				while (urls.hasMoreElements()) {
					url = urls.nextElement();
					// 同 getFileInputStream:按 URL 开流,getFile() 不是文件系统路径
					result = openUrlStream(url);
					if (result != null) {
						break;
					}
				}
			}
			if (result != null) {
				return true;
			}
		} catch (IOException e) {
			logger.error("existFile method execution failed", e);
		} finally {
			if (result != null) {
				result.close();
			}
		}
		return false;
	}

	/**
	 * 读取文件到二进制数组中
	 * 
	 * @param file
	 * @return
	 */
	public static byte[] readAsBytes(Object file) {
		if (file == null) {
			return null;
		}
		try (InputStream in = getFileInputStream(file)) {
			return IOUtil.getBytes(in);
		} catch (Exception e) {
			logger.error("failed to read the file: {}", e.getMessage(), e);
			return null;
		}
	}

	/**
	 * 将字符串存为文件
	 * 
	 * @param content
	 * @param fileName
	 * @param charset
	 * @throws Exception
	 */
	public static void putStrToFile(String content, String fileName, String charset) throws Exception {
		FileOutputStream fos = null;
		OutputStreamWriter osw = null;
		BufferedWriter writer = null;
		try {
			File writeFile = new File(fileName);
			createFolder(writeFile.getParent());
			fos = new FileOutputStream(writeFile);
			if (charset != null) {
				osw = new OutputStreamWriter(fos, charset);
			} else {
				osw = new OutputStreamWriter(fos);
			}
			writer = new BufferedWriter(osw);
			writer.write(content);
			writer.flush();
		} catch (Exception e) {
			throw e;
		} finally {
			IOUtil.closeQuietly(writer, osw, fos);
		}
	}

	/**
	 * 递归将指定文件夹下面的文件（直到最底层文件夹）放入数组中
	 * 
	 * @param parentFile
	 * @param fileList
	 * @param filters
	 */
	public static void getPathFiles(File parentFile, List fileList, String[] filters) {
		// 文件为空或不存在,跳出处理
		if (parentFile == null || !parentFile.exists()) {
			return;
		}
		if (parentFile.isDirectory()) {
			File[] files = parentFile.listFiles();
			// IO错误或无权限时listFiles()返回null
			if (files == null) {
				return;
			}
			for (int loop = 0; loop < files.length; loop++) {
				if (!files[loop].isDirectory()) {
					matchFilters(fileList, files[loop], filters);
				} else {
					getPathFiles(files[loop], fileList, filters);
				}
			}
		} else {
			matchFilters(fileList, parentFile, filters);
		}
	}

	/**
	 * 获取指定路径下符合条件的文件
	 * 
	 * @param baseDir
	 * @param filters
	 * @return
	 */
	public static List getPathFiles(Object baseDir, String[] filters) {
		if (baseDir == null) {
			return null;
		}
		List fileList = new ArrayList();
		File file;
		if (baseDir instanceof String) {
			file = getFile((String) baseDir);
		} else {
			file = (File) baseDir;
		}
		getPathFiles(file, fileList, filters);
		return fileList;
	}

	/**
	 * 判断是否跟路径
	 * 
	 * @param path
	 * @return
	 */
	public static boolean isRootPath(String path) {
		// (jre8同步适配:String.isBlank为JDK11+,改trim判空)
		if (path == null || path.trim().isEmpty()) {
			return false;
		}
		String trimmed = path.trim();
		// 处理 file: 前缀
		if (trimmed.startsWith("file:")) {
			trimmed = trimmed.substring(5);
		}
		// Unix/Linux绝对路径
		if (trimmed.startsWith("/")) {
			return true;
		}
		// Windows绝对路径 (如 D:\ 或 D:/)
		if (trimmed.length() >= 2 && Character.isLetter(trimmed.charAt(0)) && trimmed.charAt(1) == ':') {
			return true;
		}
		return false;
	}

	/**
	 * 递归匹配文件名称获取文件
	 * 
	 * @param fileList
	 * @param file
	 * @param filters
	 */
	private static void matchFilters(List fileList, File file, String[] filters) {
		if (filters == null || filters.length == 0) {
			fileList.add(file);
		} else {
			for (int i = 0; i < filters.length; i++) {
				if (StringUtil.matches(file.getName(), filters[i])) {
					fileList.add(file);
					break;
				}
			}
		}
	}

	/**
	 * 新建目录
	 * 
	 * @param folderPath 目录
	 * @return 返回目录创建后的路径
	 */
	public static void createFolder(String folderPath) {
		try {
			File tmpFile = new File(folderPath);
			if (!tmpFile.exists()) {
				tmpFile.mkdirs();
			}
		} catch (Exception e) {
			logger.error("failed to create the folder:{}, error{}", folderPath, e.getMessage());
		}
	}

	/**
	 * 新建文件
	 * 
	 * @param filePathAndName 文本文件完整绝对路径及文件名
	 * @param fileContent     文本文件内容
	 * @return
	 */
	public static void createFile(String filePathAndName, String fileContent) {
		FileWriter resultFile = null;
		PrintWriter myFile = null;
		try {
			File myFilePath = new File(filePathAndName);
			if (!myFilePath.exists()) {
				if (!myFilePath.getParentFile().exists()) {
					myFilePath.getParentFile().mkdirs();
				}
				if (fileContent == null) {
					myFilePath.createNewFile();
				}
			}
			if (fileContent != null) {
				resultFile = new FileWriter(myFilePath);
				myFile = new PrintWriter(resultFile);
				myFile.println(fileContent);
			}
		} catch (Exception e) {
			logger.error("failed to create the file:{}, error{}", filePathAndName, e.getMessage());
		} finally {
			IOUtil.closeQuietly(myFile, resultFile);
		}
	}

	/**
	 * 删除文件
	 * 
	 * @param filePathAndName 文本文件完整绝对路径及文件名
	 * @return Boolean 成功删除返回true失败或文件不存在返回false
	 */
	public static boolean delFile(String filePathAndName) {
		try {
			File myDelFile = new File(filePathAndName);
			if (myDelFile.exists()) {
				// 如实返回删除结果,失败(如目录非空、文件被锁定)返回false
				return myDelFile.delete();
			}
		} catch (Exception e) {
			logger.error("failed to delete the file:{}, error{}", filePathAndName, e.getMessage());
		}
		return false;
	}

	/**
	 * 删除文件夹
	 * 
	 * @param folderPath 文件夹完整绝对路??
	 * @return
	 */
	public static void delFolder(String folderPath) {
		try {
			// 删除子文件
			delAllFile(folderPath);
			// 删除当前文件夹
			new File(folderPath).delete();
		} catch (Exception e) {
			logger.error("delFolder method execution failed", e);
		}
	}

	/**
	 * 删除指定文件夹下??有文??
	 * 
	 * @param path 文件夹完整绝对路??
	 * @return
	 * @return
	 */
	public static boolean delAllFile(String path) {
		boolean result = false;
		File file = new File(path);
		if (!file.exists()) {
			return result;
		}
		if (!file.isDirectory()) {
			return result;
		}
		String[] tempList = file.list();
		// IO错误或无权限时list()返回null
		if (tempList == null) {
			return result;
		}
		File temp = null;
		for (int i = 0; i < tempList.length; i++) {
			if (path.endsWith(File.separator)) {
				temp = new File(path + tempList[i]);
			} else {
				temp = new File(path + File.separator + tempList[i]);
			}
			if (temp.isFile()) {
				temp.delete();
			}
			if (temp.isDirectory()) {
				if (path.endsWith(File.separator)) {
					delAllFile(path + tempList[i]);// 先删除文件夹里面的文??
					delFolder(path + tempList[i]);// 再删除空文件??
				} else {
					delAllFile(path + File.separator + tempList[i]);// 先删除文件夹里面的文??
					delFolder(path + File.separator + tempList[i]);// 再删除空文件??
				}
				result = true;
			}
		}
		return result;
	}

	/**
	 * 删除指定路径下，文件名称正则匹配的文件
	 * 
	 * @param path
	 * @param regex
	 * @return
	 */
	public static boolean deleteMatchedFile(Object path, String[] regex) {
		List matchedFile = getPathFiles(path, regex);
		if (matchedFile != null && !matchedFile.isEmpty()) {
			logger.debug("a total of:{} files will be deleted!", matchedFile.size());
			Iterator iter = matchedFile.iterator();
			while (iter.hasNext()) {
				((File) iter.next()).delete();
			}
		}
		return true;
	}

	/**
	 * 复制单个文件
	 * 
	 * @param oldPathFile 准备复制的文件源
	 * @param newPathFile 拷贝到新绝对路径带文件名
	 * @return
	 */
	public static boolean copyFile(String oldPathFile, String newPathFile) {
		File oldfile = new File(oldPathFile);
		return copyFile(oldfile, newPathFile);
	}

	/**
	 * 复制单个文件
	 * 
	 * @param oldPathFile 准备复制的文件源
	 * @param newPathFile 拷贝到新绝对路径带文件名
	 * @return
	 */
	public static boolean copyFile(File oldPathFile, String newPathFile) {
		InputStream inStream = null;
		FileOutputStream fs = null;
		try {
			newPathFile = formatPath(newPathFile);
			File newFile = new File(newPathFile);
			createFolder(newFile.getParent());
			if (oldPathFile.exists()) { // 文件存在??
				inStream = new FileInputStream(oldPathFile); // 读入原文??
				fs = new FileOutputStream(newFile);
				byte[] buffer = new byte[1024];
				// update 2012.8.24 by chenrenfei
				int byteread = 0;
				while ((byteread = inStream.read(buffer)) != -1) {
					fs.write(buffer, 0, byteread);
				}
				fs.flush();
				return true;
			}
			logger.error("file={} does not exist! the target file to be renamed={}", oldPathFile, newPathFile);
			return false;
		} catch (Exception e) {
			logger.error("failed to copy file:{} to the target file:{}!", oldPathFile, newPathFile);
		} finally {
			IOUtil.closeQuietly(fs, inStream);
		}
		return false;
	}

	/**
	 * 复制整个文件夹的内容
	 * 
	 * @param oldPath 准备拷贝的目录
	 * @param newPath 指定绝对路径的新目录
	 */
	public static void copyFolder(String oldPath, String newPath) {
		try {
			createFolder(newPath);
			File a = new File(oldPath);
			String[] file = a.list();
			// IO错误或无权限时list()返回null
			if (file == null) {
				return;
			}
			File temp = null;
			for (int i = 0; i < file.length; i++) {
				if (oldPath.endsWith(File.separator)) {
					temp = new File(oldPath + file[i]);
				} else {
					temp = new File(oldPath + File.separator + file[i]);
				}
				if (temp.isFile()) {
					// 每个文件的流独立try-with-resources关闭,避免循环覆盖变量导致前面的流泄漏
					try (FileInputStream input = new FileInputStream(temp);
							FileOutputStream output = new FileOutputStream(
									newPath + File.separator + (temp.getName()).toString())) {
						byte[] b = new byte[1024 * 5];
						int len;
						while ((len = input.read(b)) != -1) {
							output.write(b, 0, len);
						}
						output.flush();
					}
				}
				if (temp.isDirectory()) {// 如果是子文件夹
					copyFolder(oldPath + File.separator + file[i], newPath + File.separator + file[i]);
				}
			}
		} catch (Exception e) {
			logger.error("failed to copy the whole folder, from folder:{} to folder:{}, error{}", oldPath, newPath,
					e.getMessage());
		}
	}

	/**
	 * 移动文件
	 * 
	 * @param oldPath
	 * @param newPath
	 * @param deleteOldFile
	 */
	public static void moveFile(String oldPath, String newPath, boolean deleteOldFile) {
		copyFile(oldPath, newPath);
		if (deleteOldFile) {
			delFile(oldPath);
		}
	}

	/**
	 * 移动目录
	 * 
	 * @param oldPath
	 * @param newPath
	 * @return
	 */
	public static void moveFolder(String oldPath, String newPath) {
		copyFolder(oldPath, newPath);
		delFolder(oldPath);
	}

	/**
	 * 文件改名
	 * 
	 * @param fileName
	 * @param distFile
	 * @return:1 修改成功,0:修改失败,-1:文件不存??
	 */
	public static synchronized int rename(Object fileName, String distFile) {
		File oldFile;
		if (fileName instanceof String) {
			oldFile = new File((String) fileName);
		} else {
			oldFile = (File) fileName;
		}
		if (oldFile.exists()) {
			try {
				// 如实返回renameTo结果,失败(如Windows下目标文件已存在)返回0
				return oldFile.renameTo(new File(distFile)) ? 1 : 0;
			} catch (Exception e) {
				logger.error("rename method execution failed", e);
				return 0;
			}
		} else {
			return -1;
		}
	}

	/**
	 * 获取文件的摘要，一般应用于检查文件是否被修改过（如在网络传输过程中，下载后取其摘要进行对比）
	 * 
	 * @param fileName
	 * @param digestType :like MD5
	 * @return
	 */
	public static String getFileMessageDigest(String fileName, String digestType) {
		String result = "";
		FileInputStream fin = null;
		DigestInputStream din = null;
		try {
			MessageDigest md = MessageDigest.getInstance(digestType);
			fin = new FileInputStream(fileName);
			din = new DigestInputStream(fin, md);// 构造输入流
			while ((din.read()) != -1) {
				;
			}

			byte[] re = md.digest();// 获得消息摘要
			// StringBuilder拼接,避免字符串+在循环中的O(n²)开销
			StringBuilder digest = new StringBuilder(re.length * 2);
			for (int i = 0; i < re.length; i++) {
				digest.append(Integer.toHexString((0x000000ff & re[i]) | 0xffffff00).substring(6));
			}
			result = digest.toString();
		} catch (Exception e) {
			logger.error("getFileMessageDigest method execution failed", e);
		} finally {
			IOUtil.closeQuietly(din, fin);
		}
		return result;
	}

	/**
	 * 文件路径拼接,自动在路径中间处理文件分割符
	 * 
	 * @param topPath
	 * @param lowPath
	 * @return
	 */
	public static String linkPath(String topPath, String lowPath) {
		if (lowPath != null && isRootPath(lowPath)) {
			return lowPath;
		}
		String firstPath = StringUtil.isBlank(topPath) ? "" : topPath;
		String secondPath = StringUtil.isBlank(lowPath) ? "" : lowPath;
		if (firstPath.isEmpty() && secondPath.isEmpty()) {
			return "";
		}
		if (!firstPath.isEmpty()) {
			if (firstPath.endsWith("/") || firstPath.endsWith("\\")) {
				firstPath = firstPath.substring(0, firstPath.length() - 1) + File.separator;
			} else {
				firstPath += File.separator;
			}
		} else {
			firstPath += File.separator;
		}
		if (!secondPath.isEmpty() && (secondPath.startsWith("/") || secondPath.startsWith("\\"))) {
			secondPath = secondPath.substring(1);
		}
		return firstPath.concat(secondPath);
	}

	/**
	 * 文件路径格式成本系统对应的文件格式，unix和window的文件路径区别
	 * 
	 * @param path
	 * @return
	 */
	public static String formatPath(String path) {
		if (path == null) {
			return null;
		}
		return path.replaceAll("[\\\\/]+", "/").replace("/", File.separator);
	}

	/**
	 * 根据文件名称获取具体文件
	 * 
	 * @param fileName
	 * @return
	 */
	public static File getFile(String fileName) {
		if (fileName == null) {
			return null;
		}
		String trimmed = fileName.trim();
		File result = null;
		if (trimmed.toLowerCase(Locale.ROOT).startsWith("classpath:")) {
			String realPath = trimmed.substring(10).trim();
			if (!realPath.isEmpty() && realPath.startsWith("/")) {
				realPath = realPath.substring(1);
			}
			URL url = Thread.currentThread().getContextClassLoader().getResource(realPath);
			if (url != null && "file".equals(url.getProtocol())) {
				try {
					result = new File(url.toURI());
				} catch (URISyntaxException e) {
					// 注释曾写记日志却空 catch;补 warn 并以 URL path 回退,避免 classpath 资源静默变 null
					logger.warn("classpath resource URI parse failed, fallback to URL path: {}", url, e);
					// URL path 中的空格等字符可能是 %XX 编码形式,回退时先解码;decodePath内部已保护字面加号
					result = new File(decodePath(url.getPath()));
				}
			}
		} else if (trimmed.toLowerCase(Locale.ROOT).startsWith("file:")) {
			result = new File(trimmed.substring(5));
		} else {
			result = new File(trimmed);
		}
		return result;
	}

	/**
	 * 判断路径是package还是file path
	 * 
	 * @param file
	 * @return
	 */
	public static boolean isPackage(String file) {
		if (file.trim().startsWith("classpath*:")) {
			return true;
		}
		if (file.trim().startsWith("classpath:")) {
			return true;
		}
		if (isRootPath(file)) {
			return false;
		}
		if (new File(file).exists()) {
			return false;
		}
		return true;
	}

	/**
	 * 追加文件：使用FileOutputStream
	 * 
	 * @param fileName
	 * @param content
	 */
	public static void appendFileByStream(Object fileName, String content) {
		BufferedWriter out = null;
		try {
			File appendFile = null;
			if (fileName instanceof String) {
				appendFile = new File((String) fileName);
			} else {
				appendFile = (File) fileName;
			}
			if (!appendFile.exists()) {
				appendFile.createNewFile();
			}
			// 显式UTF-8,与框架其他文件读写保持一致,避免依赖平台默认字符集导致中文乱码
			out = new BufferedWriter(
					new OutputStreamWriter(new FileOutputStream(appendFile, true), StandardCharsets.UTF_8));
			out.write(content);
		} catch (Exception e) {
			logger.error("appendFileByStream method execution failed", e);
		} finally {
			IOUtil.closeQuietly(out);
		}
	}

	/**
	 * 追加文件：使用FileWriter
	 * 
	 * @param fileName
	 * @param content
	 */
	public static void appendFileByWriter(Object fileName, String content) {
		// (jre8同步适配:显式UTF-8的追加写改用OutputStreamWriter,FileWriter无Charset构造)
		java.io.Writer writer = null;
		try {
			// 打开一个写文件器，构造函数中的第二个参数true表示以追加形式写文件
			File appendFile = null;
			if (fileName instanceof String) {
				appendFile = new File((String) fileName);
			} else {
				appendFile = (File) fileName;
			}
			if (!appendFile.exists()) {
				appendFile.createNewFile();
			}
			// 显式UTF-8,避免平台默认字符集导致中文乱码
			writer = new java.io.OutputStreamWriter(new java.io.FileOutputStream(appendFile, true),
					StandardCharsets.UTF_8);
			writer.write(content);
		} catch (IOException e) {
			logger.error("appendFileByWriter method execution failed", e);
		} finally {
			IOUtil.closeQuietly(writer);
		}
	}

	/**
	 * 追加文件：使用RandomAccessFile
	 * 
	 * @param fileName 文件名
	 * @param content  追加的内容
	 */
	public static void appendFileByRandomAccess(Object fileName, String content) {
		RandomAccessFile randomFile = null;
		try {
			// 打开一个随机访问文件流，按读写方式
			File appendFile = null;
			if (fileName instanceof String) {
				appendFile = new File((String) fileName);
			} else {
				appendFile = (File) fileName;
			}
			if (!appendFile.exists()) {
				appendFile.createNewFile();
			}
			randomFile = new RandomAccessFile(appendFile, "rw");
			// 文件长度，字节数
			long fileLength = randomFile.length();
			// 将写文件指针移到文件尾。
			randomFile.seek(fileLength);
			// writeBytes(String)只写每个字符的低8位会丢中文,按UTF-8编码写入
			randomFile.write(content.getBytes(StandardCharsets.UTF_8));
		} catch (IOException e) {
			logger.error("appendFileByRandomAccess method execution failed", e);
		} finally {
			IOUtil.closeQuietly(randomFile);
		}
	}

	/**
	 * 处理文件路径字符串，提取其的父路径
	 * 
	 * @param fileName
	 * @return
	 */
	public static String getParentPath(String fileName) {
		if (fileName == null) {
			return null;
		}
		if (fileName.lastIndexOf("/") != -1) {
			return fileName.substring(0, fileName.lastIndexOf("/"));
		}
		if (fileName.lastIndexOf("\\") != -1) {
			return fileName.substring(0, fileName.lastIndexOf("\\"));
		}
		return null;
	}

	/**
	 * 跳转路径
	 * 
	 * @param basePath
	 * @param skipFile
	 * @return
	 */
	public static String skipPath(String basePath, String skipFile) {
		String realFile = formatPath(skipFile).trim();
		if (realFile.indexOf("." + File.separator) == 0) {
			realFile = realFile.substring(2);
		}
		String pattern = ".." + File.separator;
		int index = realFile.indexOf(pattern);
		File tmpFile = new File(basePath);
		String lastFile = (index != 0) ? tmpFile.getPath() : null;
		while (index == 0) {
			lastFile = tmpFile.getParent();
			tmpFile = tmpFile.getParentFile();
			realFile = realFile.substring(3);
			index = realFile.indexOf(pattern);
		}
		return linkPath(lastFile, realFile);
	}

	/**
	 * 解码URL编码的路径，处理空白等特殊字符被转义的情况。
	 * 
	 * @param path 可能包含URL编码的路径
	 * @return 解码后的路径
	 */
	public static String decodePath(String path) {
		if (path == null || path.isEmpty()) {
			return path;
		}
		try {
			// update 2026-11-11 URL路径中的+是字面加号,不是表单编码空格;先保护+再解码%XX
			return URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8.name());
		} catch (Exception e) {
			return path;
		}
	}

	/**
	 * 用 Files.walk + Ant Path 匹配文件
	 * 
	 * @param root       根目录
	 * @param antPattern Ant 表达式（如 ** /*.java）
	 * @return 匹配到的文件列表
	 */
	public static List<Path> matchAntPath(Path root, String antPattern) throws Exception {
		PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + antPattern);
		// Files.walk的Stream持有目录句柄,必须关闭避免泄漏(Windows下锁定目录阻碍删除)
		try (Stream<Path> paths = Files.walk(root)) {
			return paths.filter(Files::isRegularFile).filter(matcher::matches).collect(Collectors.toList());
		}
	}

	public static String getJarPath(URL jarUrl) throws Exception {
		// 直接获取路径，不经过 URI，# 不会被截断！
		String path = jarUrl.getPath();
		// 先解码！顺序绝对不能错
		// update 2026-11-11 jar文件路径中的+是字面加号,URLDecoder默认把+当空格会导致a+b.jar→a b.jar;
		// 先把+保护为%2B,只让%XX参与解码
		path = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8.name());
		// 去掉 file: 前缀
		if (path.startsWith("file:")) {
			path = path.substring(5);
		}

		// 截取 ! 之前的路径
		int markIdx = path.indexOf("!");
		if (markIdx > -1) {
			path = path.substring(0, markIdx);
		}

		// Windows 路径处理
		if (IS_WINDOWS && path.startsWith("/")) {
			path = path.substring(1);
		}

		return path;
	}
}
