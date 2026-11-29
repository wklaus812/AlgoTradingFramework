package bot.data;

import bot.broker.TradeCloseReason;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class Database {
    private static String url = "jdbc:sqlite:" + System.getenv().getOrDefault("DB_PATH", "TradeHistory");

    private final static String createTradeHistoryTable = """
        CREATE TABLE IF NOT EXISTS trades (
            id                  INTEGER PRIMARY KEY AUTOINCREMENT,
            broker              TEXT NOT NULL,
            broker_trade_id     TEXT,
            instrument          TEXT NOT NULL,
            open_trade          BOOLEAN NOT NULL DEFAULT 1,
            open_price          REAL,
            close_price         REAL,
            open_date           TEXT,
            close_date          TEXT,
            trade_size          REAL,
            close_reason        TEXT CHECK (close_reason IN ('TAKE_PROFIT', 'STOP_LOSS', 'TRAILING_STOP_LOSS', 'STRATEGY_EXIT', 'UNKNOWN'))
        );
        """;

    // Ensures there will only be one open trade at a time for a given broker and instrument
    private final static String createUniqueIndex = """
            CREATE UNIQUE INDEX IF NOT EXISTS idx_one_open_per_instrument_per_broker
                ON trades(broker, instrument)
                WHERE open_trade = 1;
            """;

    // Sets the URL to memory for test contexts
    public static void connectTestContext(String testUrl) {
        url = testUrl;
        connect();
    }

    public static void connect() {
        try (Connection conn = DriverManager.getConnection(url)) {
            if (conn != null) {
                System.out.println("Connected to database.");
            }
        } catch (SQLException e) {
            throw new DatabaseException("Error connecting to database", e);
        }
        createDatabase();
    }

    private static void createDatabase() {
        try (Connection conn = DriverManager.getConnection(url)) {
            java.sql.Statement stmt = conn.createStatement();
            stmt.execute(createTradeHistoryTable);
            stmt.execute(createUniqueIndex);
            System.out.println("trades table created");
        } catch (SQLException e) {
            throw new DatabaseException("Error creating trades table", e);
        }
    }

    // Logs a new open trade
    public static boolean insertOpenTrade(String broker, String tradeId, String instrument, double openPrice, String openDate, double tradeSize) {
        String sql = """
                INSERT INTO trades(broker, broker_trade_id, instrument, open_trade, open_price, open_date, trade_size)
                            VALUES(?, ?, ?, 1, ?, ?, ?);
                """;

        try (Connection conn = DriverManager.getConnection(url); PreparedStatement pstmt = conn.prepareStatement(sql)) {
            // Set the statement parameters
            pstmt.setString(1, broker);
            pstmt.setString(2, tradeId);
            pstmt.setString(3, instrument);
            pstmt.setDouble(4, openPrice);
            pstmt.setString(5, openDate);
            pstmt.setDouble(6, tradeSize);

            // Execute query
            pstmt.executeUpdate();
            System.out.println("trade inserted");
            return true;
        } catch (SQLException e) {
            throw new DatabaseException("Error inserting trade to database for tradeId " + tradeId, e);
        }
    }

    // Marks a trade with the provided tradeId and broker as closed
    public static boolean closeOpenTrade(String tradeId, String broker, double closePrice, String closeDate, TradeCloseReason closeReason) {
        String sql = """
                UPDATE  trades
                SET     close_price     = ?,
                        close_date      = ?,
                        open_trade      = 0,
                        close_reason    = ?
                WHERE   broker_trade_id = ? AND
                        broker          = ? AND
                        open_trade      = 1
                """;

        try (Connection conn = DriverManager.getConnection(url); PreparedStatement pstmt = conn.prepareStatement(sql)) {
            // Set the statement parameters
            pstmt.setDouble(1, closePrice);
            pstmt.setString(2, closeDate);
            pstmt.setString(3, closeReason.toString());
            pstmt.setString(4, tradeId);
            pstmt.setString(5, broker);

            // Execute query
            int rowsUpdated = pstmt.executeUpdate();
            if (rowsUpdated > 0) {
                System.out.println("Trade closed");
                return true;
            } else {
                System.out.println("No open trades found");
                return false;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Error closing trade in database for tradeId " + tradeId, e);
        }

    }

    public static String getOpenTradeId(String broker, String instrument) {
        String sql = """
                SELECT  broker_trade_id
                FROM    trades
                WHERE   broker          = ?  AND
                        instrument      = ?  AND
                        open_trade      = 1;
                """;

        try (Connection conn = DriverManager.getConnection(url); PreparedStatement pstmt = conn.prepareStatement(sql)) {
            // Set the statement parameters
            pstmt.setString(1, broker);
            pstmt.setString(2, instrument);

            // Execute the query and return the trade id, if found
            ResultSet rs = pstmt.executeQuery();
            if (rs.next()) {
                return rs.getString("broker_trade_id");
            }
            return null;
        } catch (SQLException e) {
            throw new DatabaseException("Error querying open trade for " + broker + " broker and " + instrument + " instrument", e);
        }
    }

    public static List<String> getOpenTradeIds(String broker) {
        String sql = """
                SELECT  broker_trade_id
                FROM    trades
                WHERE   broker          = ?  AND
                        open_trade      = 1
                ORDER BY broker_trade_id;
                """;

        try (Connection conn = DriverManager.getConnection(url); PreparedStatement pstmt = conn.prepareStatement(sql)) {
            List<String> openTradeIds = new ArrayList<>();

            // Set the statement parameters
            pstmt.setString(1, broker);

            // Executes the query and adds each trade id to a list
            ResultSet rs = pstmt.executeQuery();
            while (rs.next()) {
                openTradeIds.add(rs.getString("broker_trade_id"));
            }
            return openTradeIds;
        } catch (SQLException e) {
            throw new DatabaseException("Error querying open trades for " + broker + " broker", e);
        }
    }

    public static void printAllRows() {
        String sql = """
                SELECT  *
                FROM    trades
                """;

        try (Connection conn = DriverManager.getConnection(url); PreparedStatement pstmt = conn.prepareStatement(sql)) {
            // Executes the query and prints each row
            ResultSet rs = pstmt.executeQuery();
            while (rs.next()) {
                System.out.println(
                        "id=" + rs.getInt("id") +
                                ", broker=" + rs.getString("broker") +
                                ", broker_trade_id=" + rs.getString("broker_trade_id") +
                                ", instrument=" + rs.getString("instrument") +
                                ", open_trade=" + rs.getBoolean("open_trade") +
                                ", open_price=" + rs.getDouble("open_price") +
                                ", open_date=" + rs.getString("open_date") +
                                ", close_price=" + rs.getDouble("close_price") +
                                ", close_date=" + rs.getString("close_date") +
                                ", trade_size=" + rs.getDouble("trade_size") +
                                ", close_reason=" + rs.getString("close_reason")
                );
            }
        } catch (SQLException e) {
            throw new DatabaseException("Error printing all rows from trades table", e);
        }
    }

}
