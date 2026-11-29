package bot.engine;

import bot.broker.Broker;
import bot.broker.FilledTradeDetails;
import bot.broker.OrderDetails;
import bot.broker.TradeCloseReason;
import bot.data.Database;
import bot.data.DatabaseException;
import org.ta4j.core.*;
import org.ta4j.core.indicators.ATRIndicator;
import org.ta4j.core.utils.BarSeriesUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;

import static bot.engine.PositionSizer.MIN_ACCOUNT_BALANCE;

public class TradingEngine {
    private final Broker broker;
    private final Strategy strategy;
    private final String instrumentName;
    private final BarSeries series;

    public TradingEngine(Broker broker, Strategy strategy, String instrumentName, BarSeries series) {
        this.broker = broker;
        this.strategy = strategy;
        this.instrumentName = instrumentName;
        this.series = series;
    }

    // Gets the latest bar, adds it to the series, and runs the strategy
    public void run() {
        // Get current account balance and latest bar
        BigDecimal accountBalance = broker.getAccountBalance();
        if (accountBalance.compareTo(MIN_ACCOUNT_BALANCE) < 0) return;  // Don't trade if account balance is < specified minimum ($10)
        updateSeriesWithLatestBar();

        // Check entry and exit conditions
        int endIndex = series.getEndIndex();
        if (strategy.shouldEnter(endIndex) && Database.getOpenTradeId(broker.getBrokerName(), instrumentName) == null) {
            enterTrade(accountBalance);
        } else if (strategy.shouldExit(endIndex) && Database.getOpenTradeId(broker.getBrokerName(), instrumentName) != null) {
            closePosition();
        }
    }

    // Gets the most recent bar from the broker and adds it to the series
    private void updateSeriesWithLatestBar() {
        // Get new bar and add to series or update if a bar already exists for time frame
        Bar newBar = broker.getLatestBar(instrumentName);
        if (!series.getLastBar().getEndTime().equals(newBar.getEndTime())) {
            System.out.println("Bar added to " + instrumentName + ", close price = " + newBar.getClosePrice().doubleValue());
            series.addBar(newBar);
        } else {
            BarSeriesUtils.replaceBarIfChanged(series, newBar);
            System.out.println("Last bar replaced for " + instrumentName + ", close price = " + newBar.getClosePrice().doubleValue());
        }
    }

    private void enterTrade(BigDecimal accountBalance) {
        // Place market order with Broker
        // Determine ATR, stop loss, and take profit
        double stopLossAtrMultiplier = 1.5;
        double takeProfitAtrMultiplier = 3;

        ATRIndicator atr = new ATRIndicator(series, 14);
        double atrValue = atr.getValue(series.getEndIndex()).doubleValue();
        double stopLossDistance = atrValue * stopLossAtrMultiplier;
        double takeProfit = atrValue * takeProfitAtrMultiplier + series.getLastBar().getClosePrice().doubleValue();

        // Position size = (Account size * risk %) / (stop distance in pips * pipValue per unit)
        long tradeSize = PositionSizer.calculateUnits(
                accountBalance,                             // Account Balance
                new BigDecimal("0.01"),                 // Risk percentage
                new BigDecimal(stopLossDistance),           // Stop Loss Distance
                instrumentName,                             // Currency Pair as String (e.g. EUR_USD)
                "USD",                                      // Account currency
                broker.getClosePriceInUsd(instrumentName)   // Latest close price in USD
        );
        if (tradeSize == 0) return;

        // Stop Loss and Take Profit details
        OrderDetails orderDetails = new OrderDetails();
        orderDetails.setStopLoss(getRoundedValue(instrumentName, new BigDecimal(stopLossDistance)), true);
        orderDetails.setTakeProfitPrice(getRoundedValue(instrumentName, new BigDecimal(takeProfit)));

        // Place trade and log if successful
        FilledTradeDetails fillDetails = broker.placeMarketOrder(instrumentName, Math.toIntExact(tradeSize), orderDetails);
        if (fillDetails != null) {
            try {
                Database.insertOpenTrade(broker.getBrokerName(), fillDetails.getTradeId(), instrumentName, fillDetails.getFillPrice().doubleValue(),
                        fillDetails.getFillDate().toString(), fillDetails.getUnits().doubleValue());
            } catch (DatabaseException e) {
                // Log in SL4J
                System.out.println("Error inserting trade to database for TradeId " + fillDetails.getTradeId());
            }

            // SL4J log here: current date/time, Instrument, fill price, trade size, stop loss price, and take profit price
        }

    }

    private void closePosition() {
        // Close trade and log if successful
        String tradeId = Database.getOpenTradeId(broker.getBrokerName(), instrumentName);
        FilledTradeDetails fillDetails = broker.closePosition(instrumentName, tradeId);
        if (fillDetails != null) {
            Database.closeOpenTrade(tradeId, broker.getBrokerName(), fillDetails.getFillPrice().doubleValue(),
                    fillDetails.getFillDate().toString(), TradeCloseReason.STRATEGY_EXIT);

            // SL4J log here: current date/time, Instrument, close price, trade size, gross profit, net profit, return
        }
    }

    // Gets a rounded value based on the instrument
    private static BigDecimal getRoundedValue(String instrument, BigDecimal value) {
        BigDecimal roundedValue;

        if (instrument.contains("JPY")) {
            roundedValue = value.setScale(3, RoundingMode.HALF_UP);
        } else {
            roundedValue = value.setScale(5, RoundingMode.HALF_UP);
        }

        return roundedValue;
    }

    public String getInstrument() {
        return instrumentName;
    }
}

