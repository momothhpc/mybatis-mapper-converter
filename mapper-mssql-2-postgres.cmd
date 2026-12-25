@echo off
rem Opens the menu. Works on machines where .jar files are not linked to Java.
title Chuyen mapper MyBatis
java -jar "%~dp0target\mapper-mssql-2-postgres.jar"
if errorlevel 1 pause
