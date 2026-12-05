package bot;

import bot.broker.OandaBroker;
import bot.data.Database;
import bot.engine.TradingBot;
import bot.strategy.EmaCrossStrategyFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Main {
    private static final Logger log = LoggerFactory.getLogger(Main.class);

    public static void main(String[] args) {
        try {
            Database.connect();
            new TradingBot(new OandaBroker(), new EmaCrossStrategyFactory(), Config.getForexInstrumentNames()).run();
        } catch (RuntimeException | ExceptionInInitializerError e) {
            log.error("Run aborted", e);
            System.exit(1);
        }

    }
}