package bot.engine;

import bot.broker.Broker;
import bot.broker.BrokerException;
import bot.broker.FilledTradeDetails;
import bot.broker.TradeStatusDetails;
import bot.data.Database;
import bot.data.DatabaseException;
import bot.strategy.StrategyFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.ta4j.core.Bar;
import org.ta4j.core.BarSeries;

import java.time.Instant;
import java.util.*;

public class TradingBot {
    private final Broker broker;
    private final StrategyFactory strategyFactory;
    private final Set<String> instruments;
    private static final int HISTORICAL_BAR_COUNT = 300;
    private static final int MIN_BARS_REQUIRED = 25;

    private static final Logger log = LoggerFactory.getLogger(TradingBot.class);

    public TradingBot(Broker broker, StrategyFactory strategyFactory, Set<String> instruments) {
        this.broker = broker;
        this.strategyFactory = strategyFactory;
        this.instruments = instruments;
    }

    public void run() {
        log.info("Run started");
        reconcileDatabaseWithBroker(broker);

        // Build historical bar series for forex instruments and build trading engines for each
        LinkedHashMap<String, BarSeries> barSeriesByInstrumentName = initAllForexMovingBarSeries(broker);
        List<TradingEngine> tradingEngines = initializeTradingEngines(broker, barSeriesByInstrumentName);

        // Loop over each Trading Engine
        int countFailed = 0;
        for (TradingEngine engine : tradingEngines) {
            try {
                engine.run();
            } catch (BrokerException | DatabaseException e) {
                countFailed++;
                log.error("Engine failed for {}", engine.getInstrument(), e);
            }
        }
        log.info("Run finished: {} engines, {} failed", tradingEngines.size(), countFailed);
    }

    private void reconcileDatabaseWithBroker(Broker broker) {
        // Get a list of open trade ids from the database, for provided broker
        List<String> openTradeIds = Database.getOpenTradeIds(broker.getBrokerName()); // No try-catch intentionally, the bot should crash if this fails
        List<TradeStatusDetails> tradeStatusDetailsList = new ArrayList<>();

        // Get the status of each trade from Oanda
        for (String tradeId : openTradeIds) {
            try {
                TradeStatusDetails details = broker.getTradeStatus(tradeId);
                if (details.getTradeStatus() == TradeStatusDetails.Status.CLOSED) {
                    tradeStatusDetailsList.add(details);
                }
            } catch (BrokerException e) {
                log.warn("Could not get status for trade {}", tradeId, e);
            }
        }

        // Update the database with the closed trades
        // Calling separate update transactions for each trade is not great practice and building a custom method to update
        // in batch would be better, but in the bots current state we are limited to a maximum 28 possible open trades at a
        // time, so this is ok for now
        int closedCount = 0;
        for (TradeStatusDetails details : tradeStatusDetailsList) {
            FilledTradeDetails fill = details.getFilledTradeDetails();
            boolean updated = Database.closeOpenTrade(
                    details.getTradeId(),
                    broker.getBrokerName(),
                    details.getFilledTradeDetails().getFillPrice().doubleValue(),
                    details.getFilledTradeDetails().getFillDate().toString(),
                    details.getCloseReason()
            );
            if (updated) {
                closedCount++;
                log.info("Reconciled tradeId={}: closed at broker, reason={} fillPrice={} fillDate={}",
                        details.getTradeId(), details.getCloseReason(), fill.getFillPrice(), fill.getFillDate());
            }
        }
        log.info("Reconciliation complete: {} open trades checked, {} closed at broker",
                openTradeIds.size(), closedCount);
    }

    // Builds a map of all forex instruments, getting the number of historical bars requested
    private LinkedHashMap<String, BarSeries> initAllForexMovingBarSeries(Broker broker) {
        LinkedHashMap<String, BarSeries> barSeriesByInstrumentName = new LinkedHashMap<>();
        int minBars = Integer.MAX_VALUE;
        Instant latestBarEnd = Instant.MIN;

        for (String instrument : instruments) {
            BarSeries series = broker.getHistoricalBarSeries(instrument);
            series.setMaximumBarCount(HISTORICAL_BAR_COUNT);

            Bar last = series.getLastBar();
            log.debug("{}: {} bars, last close {} ending {}", instrument, series.getBarCount(), last.getClosePrice(), last.getEndTime());

            if (series.getBarCount() < MIN_BARS_REQUIRED) {
                log.warn("{} loaded only {} bars (need at least {})", instrument, series.getBarCount(), MIN_BARS_REQUIRED);
            }
            minBars = Math.min(minBars, series.getBarCount());
            if (last.getEndTime().isAfter(latestBarEnd)) latestBarEnd = last.getEndTime();

            barSeriesByInstrumentName.put(instrument, series);
        }

        log.info("Loaded history for {} instruments (min {} bars, latest bar ends {})", instruments.size(), minBars, latestBarEnd);
        return barSeriesByInstrumentName;
    }

    // Build Trading Engines
    private List<TradingEngine> initializeTradingEngines(Broker broker, LinkedHashMap<String, BarSeries> barSeriesByInstrumentName) {
        List<TradingEngine> tradingEngines = new ArrayList<>();

        for (String instrumentName : barSeriesByInstrumentName.keySet()) {
            TradingEngine newEngine = new TradingEngine(
                    broker,
                    strategyFactory.build(barSeriesByInstrumentName.get(instrumentName)),
                    instrumentName,
                    barSeriesByInstrumentName.get(instrumentName)
            );

            tradingEngines.add(newEngine);
        }
        return tradingEngines;
    }

}
