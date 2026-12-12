package com.buzzer;

import com.buzzer.account.AccountService;
import com.buzzer.account.AvatarImages;
import com.buzzer.account.InMemoryAvatarStore;
import com.buzzer.account.InMemoryPlayerAccountStore;
import com.buzzer.account.PlayerAccount;
import com.buzzer.model.LeaderboardEntry;
import com.buzzer.score.GameRecord;
import com.buzzer.score.PlayerRef;
import com.buzzer.score.ScoreService;
import com.buzzer.service.GameException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PhotoTest {

    private InMemoryPlayerAccountStore accountStore;
    private InMemoryAvatarStore avatars;
    private AccountService accounts;

    @BeforeEach
    void setUp() {
        accountStore = new InMemoryPlayerAccountStore();
        avatars = new InMemoryAvatarStore();
        accounts = new AccountService(accountStore, avatars);
    }

    /** A w x h image (red left half, blue right half) as a data URL. */
    private static String dataUrl(String format, int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, format.equals("png") ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, w / 2, h);
        g.setColor(Color.BLUE);
        g.fillRect(w / 2, 0, w - w / 2, h);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        String mime = format.equals("png") ? "image/png" : "image/jpeg";
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static BufferedImage decode(byte[] jpeg) throws Exception {
        return ImageIO.read(new ByteArrayInputStream(jpeg));
    }

    @Test
    void createAccountWithPhoto() throws Exception {
        PlayerAccount a = accounts.create("sara", "Sara", "secret1", dataUrl("png", 800, 600));
        assertNotNull(a.photoVersion());
        assertEquals("/api/avatars/sara?v=" + a.photoVersion(), a.photoUrl());
        assertEquals(a.photoVersion(), accountStore.find("sara").orElseThrow().photoVersion(), "version saved on the account");

        byte[] stored = accounts.photo("sara").orElseThrow();
        BufferedImage img = decode(stored);
        assertEquals(AvatarImages.SIZE, img.getWidth(), "cropped to a square and shrunk");
        assertEquals(AvatarImages.SIZE, img.getHeight());
        assertEquals((byte) 0xFF, stored[0], "re-encoded as JPEG");
        assertEquals((byte) 0xD8, stored[1]);
        assertTrue(stored.length < 60_000, "small enough for Firestore: " + stored.length);
        assertTrue(new Color(img.getRGB(10, 128)).getRed() > 200, "centre crop keeps the red half on the left");
        assertTrue(new Color(img.getRGB(245, 128)).getBlue() > 200, "and the blue half on the right");
    }

    @Test
    void photoIsOptional() {
        PlayerAccount a = accounts.create("omar", "Omar", "secret1", null);
        assertNull(a.photoUrl());
        assertTrue(accounts.photo("omar").isEmpty());
        assertNull(accounts.create("ali", "Ali", "secret1", "").photoUrl());
    }

    @Test
    void badPhotosAreRejectedAndNoAccountIsCreated() throws Exception {
        assertThrows(GameException.class, () -> accounts.create("sara", "Sara", "secret1", "data:text/plain;base64,aGVsbG8="));
        assertThrows(GameException.class, () -> accounts.create("sara", "Sara", "secret1", "data:image/png;base64,bm90IGFuIGltYWdl"));
        assertThrows(GameException.class, () -> accounts.create("sara", "Sara", "secret1", "data:image/png;base64,!!!"));
        assertThrows(GameException.class, () -> accounts.create("sara", "Sara", "secret1", "data:image/gif;base64,R0lGODlh"));
        String huge = "data:image/png;base64," + "A".repeat(3_000_001);
        assertThrows(GameException.class, () -> accounts.create("sara", "Sara", "secret1", huge));
        assertTrue(accountStore.find("sara").isEmpty(), "nothing saved");
        assertTrue(avatars.find("sara").isEmpty());
    }

    @Test
    void takenUsernameDoesNotOverwriteTheOtherPlayersPhoto() throws Exception {
        accounts.create("sara", "Sara", "secret1", dataUrl("jpg", 300, 300));
        byte[] before = accounts.photo("sara").orElseThrow();
        assertThrows(GameException.class, () -> accounts.create("sara", "Another", "secret1", dataUrl("png", 50, 50)));
        assertArrayEquals(before, accounts.photo("sara").orElseThrow());
    }

    @Test
    void changeRemoveAndDelete() throws Exception {
        PlayerAccount a = accounts.create("sara", "Sara", "secret1", null);
        PlayerAccount withPhoto = accounts.setPhoto("sara", dataUrl("jpg", 400, 900));
        assertNotNull(withPhoto.photoUrl());
        assertTrue(accounts.photo("sara").isPresent());

        PlayerAccount removed = accounts.removePhoto("sara");
        assertNull(removed.photoUrl());
        assertNull(accountStore.find("sara").orElseThrow().photoVersion());
        assertTrue(accounts.photo("sara").isEmpty());

        accounts.setPhoto("sara", dataUrl("png", 64, 64));
        accounts.delete("sara");
        assertTrue(accounts.photo("sara").isEmpty(), "deleting the account deletes the photo");
        assertThrows(GameException.class, () -> accounts.setPhoto("nobody", dataUrl("png", 64, 64)));
        assertEquals("sara", a.username());
    }

    @Test
    void leaderboardCarriesPhotos() throws Exception {
        accounts.create("sara", "Sara", "secret1", dataUrl("png", 64, 64));
        accounts.create("omar", "Omar", "secret1", null);
        GameRecord g = GameRecord.of("g", 0, 1L, GameRecord.FINISHED,
                List.of(new PlayerRef("sara", "Sara"), new PlayerRef("omar", "Omar")), List.of());
        List<LeaderboardEntry> board = ScoreService.leaderboard(g, accounts.photoUrls());
        LeaderboardEntry sara = board.stream().filter(e -> e.name().equals("Sara")).findFirst().orElseThrow();
        LeaderboardEntry omar = board.stream().filter(e -> e.name().equals("Omar")).findFirst().orElseThrow();
        assertNotNull(sara.photoUrl());
        assertNull(omar.photoUrl());
    }
}
