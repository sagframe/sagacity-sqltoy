@echo off
@chcp 936 >nul
rem Quarkus extension needs JDK 21 (maven.compiler.release=21), fall back to the current JAVA_HOME if E:\jdk21 is absent
if exist "E:\jdk21\bin\java.exe" (set "JAVA_HOME=E:\jdk21" & set "PATH=E:\jdk21\bin;%PATH%")
mvn clean deploy -Dmaven.test.skip=true
@pause
cmd
