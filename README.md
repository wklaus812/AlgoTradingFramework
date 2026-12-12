
# Algorithmic Trading Framework

![CI](https://github.com/wklaus812/AlgoTradingFramework/actions/workflows/ci.yml/badge.svg)

A Java forex trading bot built around a pluggable broker and strategy design. Running once every weekday, the bot reconciles its trade history against the broker, evaluates a strategy on daily candles, and places risk-sized orders. It is containerized with Docker and scheduled with cron.

> **Practice account only.** The Oanda endpoint is hardcoded to the practice (paper trading) API. This is an educational project, not financial advice.

## Why this exists

This project started out because of an interest in automated trading systems and the forex market. As I worked on it, I became interested in switching the bot from a simple script to a more robust piece of software that had room to grow as my interests shifted. It was a way to learn how to work with trading APIs like Oanda's, which I had no prior experience with, and to get more experience with Docker and AWS, which I had only limited experience with.

This project is by no means perfect, and there are a few things I would do differently in hindsight. For example, I would use a managed database instead of SQLite, and I would start with a broker like Alpaca that supports a larger range of asset classes. SQLite is mostly an artifact of this project originally being intended to run on a Raspberry Pi. More on that decision below.

## What it does

Each run (one per weekday) does the following:

1. **Reconciles** the local SQLite trade history with Oanda. Trades that were closed at the broker (stop loss, take profit) are marked closed locally, along with the close reason.
2. **Loads history**: about 250 daily candles for each of 28 currency pairs.
3. **Evaluates the strategy** for each pair and places or closes trades.

The example strategy is a long-only EMA cross: enter when the close crosses above the 25-period EMA, exit when it crosses back below.

Risk management on entry:

- **Position size** is 1% of account balance divided by the stop distance, with pip value and quote-currency conversion handled per pair (including JPY pairs).
- **Server-side exits:** a trailing stop at 1.5 x ATR(14) and a take profit at 3 x ATR(14) above the entry price, placed with the order so they protect the position even when the bot isn't running.
- **Guardrails:** at most one open trade per broker and instrument (enforced by a partial unique index), and no trading below a $10 account balance.

## Architecture

```
Main
 └── TradingBot ── reconciles DB with broker, builds one engine per instrument
      └── TradingEngine (per instrument)
           ├── Broker (interface) ──── OandaBroker
           ├── Strategy ◄──────────── StrategyFactory ── EmaCrossStrategyFactory
           ├── PositionSizer
           └── Database (SQLite trade history)
```

- **`Broker`** abstracts the exchange: account balance, candles, orders, trade status. `OandaBroker` is the only implementation today.
- **`StrategyFactory`** builds a [ta4j](https://github.com/ta4j/ta4j) `Strategy` from a bar series, so new strategies are new classes, not engine changes.
- **`TradingEngine`** runs one instrument: refresh the latest bar, evaluate entry and exit, and place or close the trade.
- **`Database`** stores every trade (broker, trade id, prices, dates, size, close reason).

## Quick start

**Requirements:** Docker, and an [Oanda practice account](https://www.oanda.com) with an API token.

```bash
git clone https://github.com/wklaus812/AlgoTradingFramework.git
cd AlgoTradingFramework
cp .env.example .env        # then fill in your practice credentials (no quotes)
docker compose run --rm --build bot
```

The trade database lives in a Docker volume (`tradingdata`), so it persists between runs.

**Without Docker** (Java 21):

```bash
export OANDA_API_TOKEN=...  OANDA_ACCOUNT_ID=...
./mvnw -DskipTests package
java -jar target/trading-bot.jar
```

## Configuration

| Setting | Where | Notes |
|---|---|---|
| `OANDA_API_TOKEN` | `.env` / environment | Practice account token. Required. |
| `OANDA_ACCOUNT_ID` | `.env` / environment | Practice account id. Required. |
| `DB_PATH` | environment | SQLite file path. Defaults to `TradeHistory`; the Docker image sets `/data/TradeHistory`. |
| Instruments | `Config.getForexInstrumentNames()` | By default, includes the 7 majors plus crosses, 28 pairs total. |
| Strategy parameters | `EmaCrossStrategyFactory`, `TradingEngine.enterTrade` | EMA period, ATR period and multipliers, risk percentage. |
| Logging | `src/main/resources/simplelogger.properties` | Level, timestamp format. Output goes to stdout. |

## Deployment

Currently deployed on an AWS Lightsail instance (Ubuntu, Docker) and run by cron on weekdays.

1. Create an Ubuntu instance with at least 2 GB of RAM (the Maven build inside Docker is the memory-hungry step), and install Docker with the compose plugin.
2. Set the **server timezone** to `America/New_York` (`sudo timedatectl set-timezone America/New_York`), the same zone the code uses to align Oanda's daily candles. On this setup `CRON_TZ` was not honored, so the schedule depends on the system timezone.
3. Clone the repo, create `.env` with `chmod 600`, and run it once by hand to verify.
4. Add the cron entry (`crontab -e`):

   ```
   45 16 * * 1-5 (cd /home/ubuntu/AlgoTradingFramework && /usr/bin/docker compose run --rm -T bot) >> /home/ubuntu/bot.log 2>&1
   ```

   `-T` is required because cron has no terminal. The run time (16:45 Eastern) is 15 minutes before the daily candle closes at 17:00 New York.
5. After pulling new code, run `docker compose build`. Cron's `docker compose run` does not rebuild the image.

Logs are timestamped (UTC, since the container runs in UTC). Quick health check:

```bash
grep -E "Run finished|ERROR|WARN" ~/bot.log | tail
```
Example output:
```console
2026-12-07T21:45:37Z INFO TradingBot - Run finished: 28 engines, 0 failed
2026-12-08T21:45:37Z INFO TradingBot - Run finished: 28 engines, 0 failed
2026-12-09T21:45:28Z INFO TradingBot - Run finished: 28 engines, 0 failed
```

## Testing

```bash
./mvnw test
```

73 tests (JUnit 5, Mockito) cover position sizing, the engine and bot logic against a `FakeBroker` test double, SQLite behavior against a temporary database, the Oanda broker's response handling, and the strategy's entry and exit signals on synthetic series. CI (GitHub Actions) runs the test suite and builds the Docker image on every push.

## Design decisions

- **Broker and Strategy:** Interfaces allow the engine to operate independently of the Broker and Strategy, letting you easily swap between additional brokers and strategies.
- **Trade Reconciliation:** Stop loss and take profit orders are managed by the broker, which means trades could be closed while the bot is asleep. Before each run, the open trades in the local database are reconciled with the broker. To ensure the bot doesn't trade in an incorrect state, the bot will crash if there are any issues reading the database.
- **Engine Isolation:** Per-engine errors are caught and logged, so if the engine for a single instrument fails, the others will still run.
- **SQLite Trade History:** It needs no infrastructure and was a natural fit for the Raspberry Pi this project was first meant to run on. The tradeoff is that state lives on one machine's disk, which is why a managed database is on the roadmap.
- **Partial Unique Index:** Ensures that there is only one open trade for a given broker and instrument combination.
- **New York Time Zone Alignment:** The bot was originally aligned to Chicago time, but this produced a tiny extra candle every weekend (a one-hour fragment), which skewed ATR and EMA. Checking Oanda's candles under both settings confirmed that switching to New York time resolves this issue.
- **Stop Loss and Take Profit:** The trailing stop and take profit are attached to the order, so the position is protected between daily runs.
- **External Scheduling:** Originally, when this project ran on a Raspberry Pi, the bot had sleep code in Java, leading to a long-running process that, if interrupted for any reason, would not restart automatically. Now cron and Docker handle the scheduling and isolation on an AWS instance, which removes that risk and is a much better approach.

## Known limitations

- **One-way Reconciliation:** It closes trades the database thinks are open but the broker has already closed. If an order fills and the database insert then fails, the position is live but untracked (the bot logs a loud error with every field needed to recover it by hand).
- **Unfinished Daily Candles:** The bot runs shortly before the daily close, so a signal may differ slightly from the finished candle.
- **Long-only:** Short selling is not currently supported. Limited to a single strategy and position per instrument.
- **Backtesting:** Not implemented yet (this is on the roadmap below).
- **Alerting:** None beyond the log file, so failed runs are only visible if you check it.
- **Endpoint:** The Oanda paper trading endpoint is hardcoded.

## Roadmap

- Basic backtest runner using ta4j's `BarSeriesManager` and `TradingRecord`
- Additional broker (Alpaca) for ETFs and stocks
- Explore a serverless deployment (Lambda plus a managed database)
- Broker-to-database reconciliation (detect untracked live positions)
- Support for additional candle lengths
- Trade history analytics

## License

MIT. See [LICENSE](LICENSE).
