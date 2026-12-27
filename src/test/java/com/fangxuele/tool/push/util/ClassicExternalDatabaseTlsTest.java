package com.fangxuele.tool.push.util;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.Test;
import static org.junit.Assert.*;

public class ClassicExternalDatabaseTlsTest {
    @Test public void explicitTlsValidatesBothDatabaseFamilies() {
        try (var mysql=new HikariDataSource(); var sqlServer=new HikariDataSource()){
            HikariUtil.configureDataSource(mysql,HikariUtil.DB_TYPE_MYSQL,"127.0.0.1:3306/fixture","fixture","fixture",true);
            assertEquals("VERIFY_IDENTITY",mysql.getDataSourceProperties().getProperty("sslMode"));
            assertEquals("false",mysql.getDataSourceProperties().getProperty("allowPublicKeyRetrieval"));
            HikariUtil.configureDataSource(sqlServer,HikariUtil.DB_TYPE_SQL_SERVER,"127.0.0.1:1433;databaseName=fixture","fixture","fixture",true);
            assertEquals("true",sqlServer.getDataSourceProperties().getProperty("encrypt"));
            assertEquals("false",sqlServer.getDataSourceProperties().getProperty("trustServerCertificate"));
        }
    }
    @Test public void tlsOverridesFailBeforeAnyConnection() {
        try (var ds=new HikariDataSource()){
            assertThrows(IllegalArgumentException.class,()->HikariUtil.configureDataSource(ds,HikariUtil.DB_TYPE_MYSQL,"127.0.0.1:3306/fixture?sslMode=DISABLED","fixture","fixture",true));
            assertThrows(IllegalArgumentException.class,()->HikariUtil.configureDataSource(ds,HikariUtil.DB_TYPE_SQL_SERVER,"127.0.0.1:1433;trustServerCertificate=true","fixture","fixture",true));
        }
    }
}
