@echo off
@chcp 936 >nul
rem Quarkus extension needs JDK 21 (maven.compiler.release=21), fall back to the current JAVA_HOME if E:\jdk21 is absent
if exist "E:\jdk21\bin\java.exe" (set "JAVA_HOME=E:\jdk21" & set "PATH=E:\jdk21\bin;%PATH%")
if not defined JAVA_HOME (
	echo JAVA_HOME is not set and E:\jdk21 was not found. Quarkus extension requires JDK 21+.
	goto fail
)

rem Runtime 1.x 的 extension-descriptor 校验会查找同版本 deployment 制品;全新版本首次发布时
rem deployment 尚未 install,直接 deploy 会报 "Deployment artifact ... is missing ..."。
rem 因此先跳过校验 install runtime,再 install deployment,最后正常 deploy runtime(此时校验可过)。
call mvn clean install -Dmaven.test.skip=true -DskipExtensionValidation=true
if errorlevel 1 goto fail

pushd ..\sqltoy-orm-quarkus-deployment
call mvn clean install -Dmaven.test.skip=true
if errorlevel 1 (popd & goto fail)
popd

call mvn clean deploy -Dmaven.test.skip=true
if errorlevel 1 goto fail

echo Quarkus runtime 1.x deployed. Now run ..\sqltoy-orm-quarkus-deployment\mvn-deploy.bat to deploy the deployment artifact.
@pause
exit /b 0

:fail
echo Quarkus runtime deploy failed.
@pause
exit /b 1
