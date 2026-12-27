package com.fangxuele.tool.push.util;

import com.fangxuele.tool.push.App;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * <pre>
 * Hikari连接池工具
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2019/6/20.
 */
public class HikariUtil {
    private volatile static HikariDataSource hikariDataSource;

    public static final String DB_TYPE_MYSQL = "MySQL";
    public static final String DB_TYPE_SQL_SERVER = "SQL Server";

    /**
     * 根据数据库类型构建JDBC URL
     */
    public static String buildJdbcUrl(String dbType, String dbUrl) {
        if (DB_TYPE_SQL_SERVER.equals(dbType)) {
            return "jdbc:sqlserver://" + dbUrl;
        }
        return "jdbc:mysql://" + dbUrl;
    }

    /**
     * 根据数据库类型设置数据源属性
     */
    public static void configureDataSource(HikariDataSource ds, String dbType, String dbUrl, String dbUser, String dbPassword) {
        configureDataSource(ds,dbType,dbUrl,dbUser,dbPassword,false);
    }

    public static void configureDataSource(HikariDataSource ds, String dbType, String dbUrl, String dbUser, String dbPassword, boolean verifyTls) {
        if (verifyTls) {
            // Driver URL parameters can override datasource properties; refuse incompatible overrides.
            String decoded=java.net.URLDecoder.decode(dbUrl,java.nio.charset.StandardCharsets.UTF_8);
            if(java.util.regex.Pattern.compile("(?i)[?;&(]\\s*(sslmode|usessl|requiressl|verifyservercertificate|allowpublickeyretrieval|encrypt|trustservercertificate|hostnameincertificate)\\s*=").matcher(decoded).find())
                throw new IllegalArgumentException("验证 TLS 模式下不能在连接地址中覆盖 TLS 安全参数");
        }
        ds.setJdbcUrl(buildJdbcUrl(dbType, dbUrl));
        ds.setUsername(dbUser);
        ds.setPassword(dbPassword);
        if (DB_TYPE_SQL_SERVER.equals(dbType)) {
            ds.addDataSourceProperty("encrypt", Boolean.toString(verifyTls));
            ds.addDataSourceProperty("trustServerCertificate", Boolean.toString(!verifyTls));
        } else {
            ds.addDataSourceProperty("sslMode",verifyTls?"VERIFY_IDENTITY":"DISABLED");
            ds.addDataSourceProperty("autoReconnect", Boolean.toString(!verifyTls));
            ds.addDataSourceProperty("serverTimezone", "UTC");
            ds.addDataSourceProperty("characterEncoding", "utf-8");
            ds.addDataSourceProperty("allowPublicKeyRetrieval", Boolean.toString(!verifyTls));
        }
    }

    /**
     * 获取数据源
     *
     * @return HikariDataSource
     */
    public static HikariDataSource getHikariDataSource() {
        if (hikariDataSource == null || hikariDataSource.isClosed()) {
            synchronized (HikariUtil.class) {
                if (hikariDataSource == null || hikariDataSource.isClosed()) {
                    String dbType = App.config.getDbType();
                    String dbUrl = App.config.getMysqlUrl();
                    String dbUser = App.config.getMysqlUser();
                    String dbPassword = App.config.getMysqlPassword();

                    hikariDataSource = new HikariDataSource();
                    configureDataSource(hikariDataSource, dbType, dbUrl, dbUser, dbPassword, App.config.isDbTlsVerified());
                }
            }
        }
        return hikariDataSource;
    }

    /** Invalidate current pool without creating a connection just to close it. */
    public static synchronized void reset() {
        HikariDataSource source=hikariDataSource;
        hikariDataSource=null;
        if(source!=null)source.close();
    }

    /**
     * 获取连接
     *
     * @return Connection
     * @throws SQLException SQLException
     */
    public static Connection getConnection() throws SQLException {
        return getHikariDataSource().getConnection();
    }

    /**
     * 执行查询
     *
     * @param sql sql
     * @return ResultSet
     */
    public static ResultSet executeQuery(String sql) throws SQLException {
        PreparedStatement preparedStatement = getConnection().prepareStatement(sql);
        return preparedStatement.executeQuery();
    }
}
