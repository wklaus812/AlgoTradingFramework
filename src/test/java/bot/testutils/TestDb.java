package bot.testutils;

import java.sql.*;

public class TestDb {
    public static void printAllRows(String url) {
        try (Connection conn = DriverManager.getConnection(url);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT * FROM trades")) {
            while (rs.next()) {
                System.out.println("id=" + rs.getInt("id")
                        + ", broker=" + rs.getString("broker")
                        + ", broker_trade_id=" + rs.getString("broker_trade_id")
                        + ", instrument=" + rs.getString("instrument")
                        + ", open_trade=" + rs.getBoolean("open_trade")
                        + ", close_reason=" + rs.getString("close_reason"));
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }
}
