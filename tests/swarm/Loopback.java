import org.libtorrent4j.*;
import org.libtorrent4j.swig.torrent_flags_t;
import java.io.File;
import java.nio.file.*;
import java.util.List;

public final class Loopback {
    private static SessionManager localSession(int port) {
        SettingsPack settings = new SettingsPack().listenInterfaces("127.0.0.1:" + port);
        settings.setEnableDht(false);
        settings.setEnableLsd(false);
        SessionManager session = new SessionManager();
        session.start(new SessionParams(settings));
        return session;
    }

    public static void main(String[] args) throws Exception {
        TorrentInfo info = new TorrentInfo(new File("swarm/foo.torrent"));
        SessionManager seed = localSession(49651);
        SessionManager client = localSession(49652);
        try {
            seed.download(info, new File("swarm/seed"), null, null, null, TorrentFlags.SEED_MODE);
            TcpEndpoint peer = new TcpEndpoint("127.0.0.1", 49651);
            Priority[] priorities = { Priority.IGNORE, Priority.DEFAULT };
            client.download(info, new File("swarm/out"), null, priorities, List.of(peer), new torrent_flags_t());
            long deadline = System.nanoTime() + 60_000_000_000L;
            while (true) {
                TorrentHandle handle = client.find(info.infoHash());
                if (handle != null && handle.isValid()) {
                    TorrentStatus status = handle.status(true);
                    if (status.errorCode().isError()) throw new AssertionError(status.errorCode().getMessage());
                    if (status.isFinished() && status.totalWantedDone() == 65536L) break;
                    handle.swig().connect_peer(peer.swig());
                }
                if (System.nanoTime() > deadline) throw new AssertionError("Loopback download timed out");
                Thread.sleep(500);
            }
        } finally {
            client.stop();
            seed.stop();
        }
        Path received = Path.of("swarm/out/Season/episode2.bin");
        if (Files.mismatch(received, Path.of("swarm/seed/Season/episode2.bin")) != -1)
            throw new AssertionError("Selected episode content differs");
        if (Files.exists(received.resolveSibling("episode1.bin")))
            throw new AssertionError("Unselected episode was downloaded");
        System.out.println("Verified selected episode byte-for-byte over loopback.");
    }
}
