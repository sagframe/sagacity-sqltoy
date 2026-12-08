@echo off
@chcp 936 >nul
rem Quarkus extension needs JDK 21 (maven.compiler.release=21), fall back to the current JAVA_HOME if E:\jdk21 is absent
if exist "E:\jdk21\bin\java.exe" (set "JAVA_HOME=E:\jdk21" & set "PATH=E:\jdk21\bin;%PATH%")
if not defined JAVA_HOME (
	echo JAVA_HOME is not set and E:\jdk21 was not found. Quarkus extension requires JDK 21+.
	goto fail
)

rem Run ..\sqltoy-orm-quarkus\mvn-deploy.bat first: it installs the matching runtime artifact
rem (extension-descriptor validation) and deploys the runtime jar.
call mvn clean deploy -Dmaven.test.skip=true
if errorlevel 1 goto fail

echo Quarkus deployment 1.x deployed.
@pause
exit /b 0

:fail
echo Quarkus deployment deploy failed.
@pause
exit /b 1
