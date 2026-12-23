package com.myster.tracker;

import java.util.Optional;

import com.myster.net.MysterAddress;
import com.myster.net.ServerStatsCard;
import com.myster.type.MysterType;

/** One successful direct lookup. No tracker ranking, background pings or persistence. */
record DirectServer(PublicKeyIdentity identity, MysterAddress address, ServerStatsCard stats)
        implements MysterServer {
    @Override public PublicKeyIdentity getIdentity() { return identity; }

    @Override
    public ExternalName getExternalName() {
        return MysterServerImplementation.computeNodeNameFromIdentity(identity);
    }

    @Override public Optional<MysterAddress> getBestAddress() { return Optional.of(address); }
    @Override public MysterAddress[] getAddresses() { return new MysterAddress[] { address }; }
    @Override public MysterAddress[] getUpAddresses() { return getAddresses(); }

    // The stats request succeeded, but there is no independent ping measurement.
    @Override public boolean isUp() { return true; }
    @Override public int getPingTime() { return UNTRIED; }
    @Override public boolean isUntried() { return false; }
    @Override public void tryPingAgain(MysterAddress address) {}
    @Override public double getRank(MysterType type) { return 0; }

    @Override public String getServerName() { return stats.name().orElse("Unnamed"); }
    @Override public String getServerDescription() { return stats.description(); }
    @Override public long getUptime() { return stats.uptime(); }
    @Override public double getSpeed() { return stats.speed(); }

    @Override
    public boolean knowsAboutType(MysterType type) {
        return stats.fileCounts().containsKey(type.toString());
    }

    @Override
    public int getNumberOfFiles(MysterType type) {
        return stats.fileCounts().getOrDefault(type.toString(), 0);
    }

    @Override
    public int getTotalNumberOfFiles() {
        return stats.fileCounts().values().stream().mapToInt(Integer::intValue).sum();
    }
}
