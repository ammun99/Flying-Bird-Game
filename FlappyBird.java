import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import javax.sound.sampled.*;
import javax.swing.*;

/**
 * FlappyBird.java — Updated with:
 * ① Smooth double-precision physics (gravity=0.5, flap=-7.5, terminal velocity
 * cap)
 * ② Bottom-clamp instead of death — only pipe collision ends the game
 * ③ Coins spawn exclusively in the safe gap between pipe pairs (never on pipes)
 * ④ Per-level pipe requirements: 3, 4, 5, 6, 7
 * ⑤ coin.wav + lose.wav pre-loaded via javax.sound.sampled for instant,
 * non-blocking playback
 *
 * Controls: SPACE = flap / start | C = continue | R = restart
 */
public class FlappyBird extends JPanel implements ActionListener, KeyListener, MouseListener {

    // ─── Board ────────────────────────────────────────────────────────────────
    static final int W = 360, H = 640;

    // ─── Bird defaults ────────────────────────────────────────────────────────
    static final int BIRD_SX = W / 8;
    static final int BIRD_SY = H / 2 - 12; // vertically centred start
    static final int BIRD_W = 34, BIRD_H = 24;

    // ─── Pipe dimensions ─────────────────────────────────────────────────────
    static final int PIPE_W = 64, PIPE_H = 512;

    // ─── ① Physics tuning ────────────────────────────────────────────────────
    static final double GRAVITY = 0.35; // reduced for slower vertical movement
    static final double FLAP_VY = -6.0; // gentler flap — bird rises more slowly
    static final double TERMINAL_VEL = 8.0; // lower cap — less punishing falls

    // ─── Continue costs (index = level-1) ────────────────────────────────────
    // Continue cost ≈ previous level's guaranteed minimum minus 1 (affordable but
    // meaningful)
    static final int[] CONTINUE_COST = { 0, 3, 5, 7, 9 };

    // Minimum coins that MUST appear on screen each level — guaranteed by
    // placePipes()
    static final int[] MIN_COINS_PER_LEVEL = { 4, 6, 8, 10, 12 };

    // ════════════════════════════════════════════════════════════════════════════
    // ④ Level configuration — pairsToPass: 3 / 4 / 5 / 6 / 7
    // ════════════════════════════════════════════════════════════════════════════
    static class LevelCfg {
        final int pipeDelay; // ms between pipe spawns
        final double vx; // horizontal speed (negative = left)
        final int gap; // vertical gap between top and bottom pipe (px)
        final int pairsToPass; // pipe pairs needed to clear this level

        LevelCfg(int pd, double vx, int gap, int pairs) {
            this.pipeDelay = pd;
            this.vx = vx;
            this.gap = gap;
            this.pairsToPass = pairs;
        }
    }

    // Difficulty increases each level: faster speed, tighter gap, more pipes
    static final LevelCfg[] LEVELS = {
            new LevelCfg(3200, -2.2, 190, 3), // Level 1 — easiest, 3 pipes
            new LevelCfg(3000, -2.5, 175, 4), // Level 2
            new LevelCfg(2800, -2.8, 160, 5), // Level 3
            new LevelCfg(2600, -3.1, 145, 6), // Level 4
            new LevelCfg(2400, -3.4, 130, 7), // Level 5 — hardest, 7 pipes
    };

    // ════════════════════════════════════════════════════════════════════════════
    // Game State enum
    // ════════════════════════════════════════════════════════════════════════════
    enum State {
        READY, RUNNING, LEVEL_COMPLETE, GAME_OVER, WINNER
    }

    State state = State.READY;

    // ════════════════════════════════════════════════════════════════════════════
    // Inner classes (using double x/y for sub-pixel precision)
    // ════════════════════════════════════════════════════════════════════════════

    class Bird {
        double x = BIRD_SX, y = BIRD_SY;
        int w = BIRD_W, h = BIRD_H;
        Image img;

        Bird(Image img) {
            this.img = img;
        }

        void reset() {
            x = BIRD_SX;
            y = BIRD_SY;
        }
    }

    class Pipe {
        double x = W;
        int y, w = PIPE_W, h = PIPE_H;
        Image img;
        boolean passed = false;
        boolean isTop; // only top pipe increments pair-count

        Pipe(Image img, boolean isTop) {
            this.img = img;
            this.isTop = isTop;
        }
    }

    /** ③ Coin — always spawned in the gap; never placed on a pipe. */
    class Coin {
        double x;
        int y, size = 28;

        Coin(double x, int y) {
            this.x = x;
            this.y = y;
        }
    }

    // ─── Assets ──────────────────────────────────────────────────────────────
    Image bgImg, birdImg, topPipeImg, btmPipeImg, coinImg;

    // ─── ⑤ Pre-loaded sound clips for instant, non-blocking playback ─────────
    Clip coinClip, loseClip, bgMusicClip, winClip;

    // ─── Game objects ─────────────────────────────────────────────────────────
    Bird bird;
    ArrayList<Pipe> pipes = new ArrayList<>();
    ArrayList<Coin> coins = new ArrayList<>();

    double velocityY = 0.0; // ① double velocity for smooth physics

    // ════════════════════════════════════════════════════════════════════════════
    // Confetti classes (for winning screen)
    // ════════════════════════════════════════════════════════════════════════════
    class Confetti {
        double x, y;
        double w, h;
        Color color;
        double vx, vy;
        double rot, rotV;

        Confetti() {
            x = Math.random() * W;
            y = Math.random() * -H;
            w = 6 + Math.random() * 8;
            h = 8 + Math.random() * 6;
            Color[] colors = { new Color(255, 215, 0), new Color(255, 107, 107), new Color(78, 205, 196),
                    new Color(69, 183, 209), new Color(150, 230, 161), new Color(247, 151, 30), new Color(249, 83, 198) };
            color = colors[(int) (Math.random() * colors.length)];
            vy = 1.5 + Math.random() * 2.5;
            vx = (Math.random() - 0.5) * 1.5;
            rot = Math.random() * Math.PI * 2;
            rotV = (Math.random() - 0.5) * 0.15;
        }
    }
    
    ArrayList<Confetti> confettis = new ArrayList<>();
    
    private void spawnConfetti() {
        confettis.clear();
        for (int i = 0; i < 80; i++) {
            confettis.add(new Confetti());
        }
    }
    
    private void updateConfetti() {
        for (Confetti p : confettis) {
            p.x += p.vx;
            p.y += p.vy;
            p.rot += p.rotV;
            if (p.y > H + 20) {
                p.y = -20;
                p.x = Math.random() * W;
            }
        }
    }

    // ─── Timers ──────────────────────────────────────────────────────────────
    Timer gameLoop; // always-running 60 fps loop
    Timer pipeTimer; // started on first SPACE press

    // ─── Progress tracking ────────────────────────────────────────────────────
    int currentLevel = 1;
    int coinsCollected = 0; // persists across levels
    int pipePairsThisLevel = 0; // resets each level
    int coinsSpawnedThisLevel = 0; // tracks coins placed so far this level

    long levelCompleteTime = 0;

    // ─── READY hover ──────────────────────────────────────────────────────────
    double hoverAngle = 0.0;
    static final double HOVER_AMP = 7.0;

    // ─── UI flags ─────────────────────────────────────────────────────────────
    boolean showNotEnoughCoins = false;

    // ════════════════════════════════════════════════════════════════════════════
    // Constructor
    // ════════════════════════════════════════════════════════════════════════════
    FlappyBird() {
        setPreferredSize(new Dimension(W, H));
        setFocusable(true);
        addKeyListener(this);
        addMouseListener(this);

        bgImg = loadRequired("bg.png");
        birdImg = loadRequired("bird.png");
        topPipeImg = loadRequired("pipe_up.png");
        btmPipeImg = loadRequired("pipe.png");
        coinImg = loadRequired("coin.png");

        // ⑤ Pre-load WAV clips at startup so playback is instant with no delay
        coinClip = loadClip("coin_collect.wav"); // plays when bird collects a coin
        loseClip = loadClip("game_over.wav"); // plays on game over
        bgMusicClip = loadClip("background_music.wav"); // looping background music
        winClip = loadClip("win.wav"); // victory fanfare

        bird = new Bird(birdImg);

        // Main loop always runs (hover animation + physics + repaint)
        gameLoop = new Timer(1000 / 60, this);
        gameLoop.start();
        // Pipe timer starts only on first SPACE (see keyPressed)
    }

    // ════════════════════════════════════════════════════════════════════════════
    // Timer helpers
    // ════════════════════════════════════════════════════════════════════════════

    private void startSpawnTimers(int level) {
        stopSpawnTimers();
        // Pipe timer — coin is spawned inside placePipes() in the safe gap
        pipeTimer = new Timer(LEVELS[level - 1].pipeDelay, e -> placePipes());
        pipeTimer.start();
    }

    private void stopSpawnTimers() {
        if (pipeTimer != null) {
            pipeTimer.stop();
            pipeTimer = null;
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    // ③ Pipe + Coin spawning — coin always placed inside the gap
    // ════════════════════════════════════════════════════════════════════════════
    void placePipes() {
        if (state != State.RUNNING)
            return;

        LevelCfg cfg = LEVELS[currentLevel - 1];
        int rY = (int) (-PIPE_H / 4.0 - Math.random() * (PIPE_H / 2.0));

        Pipe top = new Pipe(topPipeImg, true);
        top.y = rY;
        pipes.add(top);

        Pipe bot = new Pipe(btmPipeImg, false);
        bot.y = rY + PIPE_H + cfg.gap;
        pipes.add(bot);

        // ── ③ Coin placement — guaranteed minimum per level ──────────────────
        final int MARGIN = 20; // px buffer from pipe edge
        int gapTop = top.y + PIPE_H + MARGIN; // usable gap top
        int gapBot = bot.y - MARGIN; // usable gap bottom

        if (gapBot > gapTop) {
            int minCoins = MIN_COINS_PER_LEVEL[currentLevel - 1];
            int pairsLeft = cfg.pairsToPass - pipePairsThisLevel; // including this one
            int coinsNeeded = Math.max(0, minCoins - coinsSpawnedThisLevel);

            // How many coins must we guarantee in THIS gap to still hit the minimum?
            int forcedCoins = (pairsLeft > 0)
                    ? (int) Math.ceil((double) coinsNeeded / pairsLeft)
                    : coinsNeeded;
            forcedCoins = Math.min(forcedCoins, 2); // cap at 2 per gap

            // Always spawn at least 1 with 80% chance; honour forced minimum
            int toSpawn = (Math.random() < 0.80) ? Math.max(1, forcedCoins) : forcedCoins;

            double coinX = W + PIPE_W / 2.0 - 14; // centred on pipe column
            int gapMid = (gapTop + gapBot) / 2; // vertical centre of gap
            int coinSize = 28;

            if (toSpawn == 1) {
                // Single coin: centred vertically in the gap — easiest to collect
                coins.add(new Coin(coinX, gapMid - coinSize / 2));
                coinsSpawnedThisLevel++;
            } else if (toSpawn >= 2) {
                // Two coins: stacked above and below centre with a small spread
                int spread = Math.max(coinSize + 4, (gapBot - gapTop) / 4);
                coins.add(new Coin(coinX, gapMid - coinSize / 2 - spread / 2));
                coins.add(new Coin(coinX, gapMid - coinSize / 2 + spread / 2));
                coinsSpawnedThisLevel += 2;
            }
        }

        // Spawn additional coins horizontally between this pipe pair and the next
        double framesToNextPipe = cfg.pipeDelay / 16.666;
        double pixelsToNextPipe = framesToNextPipe * Math.abs(cfg.vx);
        
        if (Math.random() < 0.75) {
            double extraCoinY = 100 + Math.random() * (H - 200);
            coins.add(new Coin(W + pixelsToNextPipe / 2.0, (int) extraCoinY));
            coinsSpawnedThisLevel++;
        }
    }

    // ════════════════════════════════════════════════════════════════════════════
    // Rendering
    // ════════════════════════════════════════════════════════════════════════════

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        draw(g2);
    }

    void draw(Graphics2D g) {
        // Background
        g.drawImage(bgImg, 0, 0, W, H, null);

        // Pipes
        for (Pipe p : pipes)
            g.drawImage(p.img, (int) p.x, p.y, p.w, p.h, null);

        // Coins
        for (Coin c : coins)
            drawCoin(g, c);

        // Bird — hover sine offset during READY state
        int birdDrawY = (state == State.READY)
                ? (int) (BIRD_SY + Math.sin(hoverAngle) * HOVER_AMP)
                : (int) bird.y;
        g.drawImage(bird.img, (int) bird.x, birdDrawY, bird.w, bird.h, null);

        drawHUD(g);

        switch (state) {
            case READY -> drawReadyOverlay(g);
            case LEVEL_COMPLETE -> drawLevelCompleteOverlay(g);
            case GAME_OVER -> drawGameOverOverlay(g);
            case WINNER -> drawWinnerOverlay(g);
            default -> {
            }
        }
    }

    void drawCoin(Graphics2D g, Coin c) {
        int cx = (int) c.x, cy = c.y;
        if (coinImg != null) {
            g.drawImage(coinImg, cx, cy, c.size, c.size, null);
        } else {
            // Fallback drawn coin
            g.setColor(new Color(255, 215, 0));
            g.fillOval(cx, cy, c.size, c.size);
            g.setColor(new Color(180, 130, 0));
            g.setStroke(new BasicStroke(2f));
            g.drawOval(cx, cy, c.size, c.size);
            g.setColor(new Color(255, 245, 160));
            g.fillOval(cx + 6, cy + 5, 7, 7);
        }
    }

    void drawHUD(Graphics2D g) {
        g.setColor(new Color(0, 0, 0, 120));
        g.fillRoundRect(4, 4, W - 8, 34, 12, 12);

        g.setFont(new Font("Arial", Font.BOLD, 14));
        LevelCfg cfg = LEVELS[currentLevel - 1];

        // Left — Level
        g.setColor(Color.WHITE);
        g.drawString("Level " + currentLevel, 12, 26);

        // Centre — Pipes X/required
        String pipeTxt = "Pipes: " + pipePairsThisLevel + "/" + cfg.pairsToPass;
        FontMetrics fm = g.getFontMetrics();
        g.setColor(Color.WHITE);
        g.drawString(pipeTxt, (W - fm.stringWidth(pipeTxt)) / 2, 26);

        // Right — Coins (gold)
        g.setColor(new Color(255, 215, 0));
        String coinTxt = coinsCollected + " \u25cf";
        g.drawString(coinTxt, W - fm.stringWidth(coinTxt) - 12, 26);
    }

    // ── Overlays ──────────────────────────────────────────────────────────────

    void drawReadyOverlay(Graphics2D g) {
        g.setColor(new Color(0, 0, 0, 145));
        g.fillRect(0, 0, W, H);

        g.setColor(Color.WHITE);
        g.setFont(new Font("Arial", Font.BOLD, 34));
        drawCentered(g, "Flappy Bird", H / 2 - 60);

        g.setFont(new Font("Arial", Font.BOLD, 20));
        drawCentered(g, "SPACE / Tap to Start", H / 2 + 10);

        g.setColor(new Color(255, 215, 0));
        g.setFont(new Font("Arial", Font.PLAIN, 14));
        drawCentered(g, "Collect coins  \u25cf  5 levels to win", H / 2 + 42);

        g.setColor(new Color(190, 190, 190));
        g.setFont(new Font("Arial", Font.PLAIN, 12));
        drawCentered(g, "Tap/C = continue    Tap/R = restart", H - 28);
    }

    void drawLevelCompleteOverlay(Graphics2D g) {
        g.setColor(new Color(0, 0, 0, 160));
        g.fillRect(0, 0, W, H);

        g.setColor(new Color(255, 215, 0));
        g.setFont(new Font("Arial", Font.BOLD, 32));
        drawCentered(g, "Level " + currentLevel + " Complete!", H / 2 - 25);

        g.setColor(Color.WHITE);
        g.setFont(new Font("Arial", Font.PLAIN, 18));
        if (currentLevel < 5)
            drawCentered(g, "Get ready for Level " + (currentLevel + 1) + "...", H / 2 + 18);

        g.setColor(new Color(255, 215, 0));
        g.setFont(new Font("Arial", Font.PLAIN, 15));
        drawCentered(g, "Total coins: " + coinsCollected, H / 2 + 52);
    }

    void drawGameOverOverlay(Graphics2D g) {
        g.setColor(new Color(0, 0, 0, 170));
        g.fillRect(0, 0, W, H);

        g.setColor(new Color(220, 60, 60));
        g.setFont(new Font("Arial", Font.BOLD, 36));
        drawCentered(g, "Game Over!", H / 2 - 100);

        g.setColor(Color.WHITE);
        g.setFont(new Font("Arial", Font.PLAIN, 16));
        LevelCfg cfg = LEVELS[currentLevel - 1];
        drawCentered(g, "Level " + currentLevel + "  \u2022  Pipes: "
                + pipePairsThisLevel + "/" + cfg.pairsToPass, H / 2 - 65);

        int divY = H / 2 - 45;

        if (currentLevel >= 2) {
            int cost = CONTINUE_COST[currentLevel - 1];
            boolean ok = coinsCollected >= cost;

            g.setColor(ok ? new Color(255, 215, 0, 55) : new Color(120, 55, 55, 55));
            g.fillRoundRect(30, divY, W - 60, 60, 12, 12);
            g.setColor(ok ? new Color(255, 215, 0) : new Color(160, 80, 80));
            g.setStroke(new BasicStroke(1.5f));
            g.drawRoundRect(30, divY, W - 60, 60, 12, 12);

            g.setFont(new Font("Arial", Font.BOLD, 17));
            g.setColor(ok ? new Color(255, 215, 0) : new Color(200, 120, 120));
            drawCentered(g, "[C]  Continue Level " + currentLevel, divY + 23);

            g.setFont(new Font("Arial", Font.PLAIN, 13));
            g.setColor(Color.WHITE);
            drawCentered(g, (ok ? "Spend " : "Need ") + cost
                    + " coins  (have: " + coinsCollected + ")", divY + 46);

            if (showNotEnoughCoins) {
                g.setColor(new Color(255, 80, 80));
                g.setFont(new Font("Arial", Font.BOLD, 13));
                drawCentered(g, "\u26a0  Not enough coins!", divY + 70);
            }
            divY += 90;
        }

        g.setColor(new Color(255, 255, 255, 40));
        g.fillRoundRect(30, divY + 5, W - 60, 44, 12, 12);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(1.2f));
        g.drawRoundRect(30, divY + 5, W - 60, 44, 12, 12);
        g.setFont(new Font("Arial", Font.BOLD, 17));
        drawCentered(g, "[R] / Tap to Restart", divY + 33);
    }

    void drawWinnerOverlay(Graphics2D g) {
        GradientPaint grad = new GradientPaint(0, 0, new Color(20, 10, 60, 235), 0, H, new Color(60, 20, 100, 235));
        g.setPaint(grad);
        g.fillRect(0, 0, W, H);
        
        for (Confetti p : confettis) {
            java.awt.geom.AffineTransform old = g.getTransform();
            g.translate(p.x + p.w / 2, p.y + p.h / 2);
            g.rotate(p.rot);
            g.setColor(p.color);
            g.fillRect((int) (-p.w / 2), (int) (-p.h / 2), (int) p.w, (int) p.h);
            g.setTransform(old);
        }

        g.setColor(new Color(255, 215, 0, 30));
        g.fillRoundRect(20, H / 2 - 160, W - 40, 260, 20, 20);
        g.setColor(new Color(255, 215, 0));
        g.setStroke(new BasicStroke(2f));
        g.drawRoundRect(20, H / 2 - 160, W - 40, 260, 20, 20);

        g.setColor(new Color(255, 215, 0));
        g.setFont(new Font("Arial", Font.BOLD, 28));
        drawCentered(g, "🎉 Congratulations! 🎉", H / 2 - 120);

        g.setColor(Color.WHITE);
        g.setFont(new Font("Arial", Font.BOLD, 32));
        drawCentered(g, "You Win! 🏆", H / 2 - 75);

        g.setColor(new Color(200, 245, 200));
        g.setFont(new Font("Arial", Font.PLAIN, 18));
        drawCentered(g, "All 5 levels cleared!", H / 2 - 40);

        g.setColor(new Color(255, 215, 0));
        g.setFont(new Font("Arial", Font.BOLD, 22));
        drawCentered(g, "⭐ Total Coins: " + coinsCollected + " ⭐", H / 2);

        g.setColor(new Color(255, 224, 240));
        g.setFont(new Font("Arial", Font.PLAIN, 15));
        drawCentered(g, "You are a Bird Game master!", H / 2 + 32);

        g.setColor(new Color(255, 255, 255, 45));
        g.fillRoundRect(60, H / 2 + 65, W - 120, 44, 12, 12);
        g.setColor(new Color(255, 255, 255, 100));
        g.setStroke(new BasicStroke(1f));
        g.drawRoundRect(60, H / 2 + 65, W - 120, 44, 12, 12);

        g.setColor(Color.WHITE);
        g.setFont(new Font("Arial", Font.BOLD, 18));
        drawCentered(g, "[R] / Tap to Play Again", H / 2 + 92);
    }

    void drawCentered(Graphics2D g, String text, int y) {
        FontMetrics fm = g.getFontMetrics();
        g.drawString(text, (W - fm.stringWidth(text)) / 2, y);
    }

    // ════════════════════════════════════════════════════════════════════════════
    // Game Logic — move()
    // ════════════════════════════════════════════════════════════════════════════

    void move() {
        if (state != State.RUNNING)
            return;

        LevelCfg cfg = LEVELS[currentLevel - 1];

        // ── ① Bird physics (double precision, terminal velocity cap) ──────────
        velocityY += GRAVITY;
        if (velocityY > TERMINAL_VEL)
            velocityY = TERMINAL_VEL; // cap fall speed
        bird.y += velocityY;

        // Top clamp — can't fly off the top
        if (bird.y < 0) {
            bird.y = 0;
            velocityY = 0;
        }

        // ── ② Bottom-clamp — NO game over for falling! ────────────────────────
        // Bird bounces off the floor; only pipe hits end the game.
        if (bird.y + bird.h > H) {
            bird.y = H - bird.h;
            velocityY = 0;
        }

        // ── Pipes — move + count pairs + ② collision check ───────────────────
        for (Pipe p : pipes) {
            p.x += cfg.vx;

            if (!p.passed && bird.x > p.x + p.w) {
                p.passed = true;
                if (p.isTop)
                    pipePairsThisLevel++; // count once per pair (top pipe only)
            }

            // ② ONLY pipe collision triggers game over
            if (collidesPipe(bird, p)) {
                triggerGameOver();
                return;
            }
        }
        pipes.removeIf(p -> p.x + p.w < 0); // memory cleanup

        // ── Coins — move + collect ─────────────────────────────────────────────
        ArrayList<Coin> toRemove = new ArrayList<>();
        for (Coin c : coins) {
            c.x += cfg.vx;
            if (collidesCoin(bird, c)) {
                toRemove.add(c);
                coinsCollected++;
                playClip(coinClip); // ⑤ coin.wav
            }
        }
        coins.removeAll(toRemove);
        coins.removeIf(c -> c.x + c.size < 0); // memory cleanup

        // ── ④ Level clear check ───────────────────────────────────────────────
        if (pipePairsThisLevel >= cfg.pairsToPass) {
            stopSpawnTimers();
            if (currentLevel == 5) {
                state = State.WINNER;
                stopBgMusic(); // stop background music
                playClip(winClip); // play victory fanfare
                spawnConfetti();
            } else {
                state = State.LEVEL_COMPLETE;
                levelCompleteTime = System.currentTimeMillis();
            }
        }
    }

    // ── ② + ⑤ Game over trigger ───────────────────────────────────────────────
    void triggerGameOver() {
        state = State.GAME_OVER;
        showNotEnoughCoins = false;
        stopSpawnTimers();
        stopBgMusic(); // silence background music
        playClip(loseClip); // ⑤ game_over.wav
    }

    // ─── AABB collision helpers ───────────────────────────────────────────────
    boolean collidesPipe(Bird b, Pipe p) {
        return b.x < p.x + p.w && b.x + b.w > p.x &&
                b.y < p.y + p.h && b.y + b.h > p.y;
    }

    boolean collidesCoin(Bird b, Coin c) {
        return b.x < c.x + c.size && b.x + b.w > c.x &&
                b.y < c.y + c.size && b.y + b.h > c.y;
    }

    // ════════════════════════════════════════════════════════════════════════════
    // Level transitions
    // ════════════════════════════════════════════════════════════════════════════

    void advanceLevel() {
        currentLevel++;
        resetForLevel(false); // keep coinsCollected
    }

    void resetForLevel(boolean fullReset) {
        if (fullReset) {
            currentLevel = 1;
            coinsCollected = 0;
        }
        pipePairsThisLevel = 0;
        coinsSpawnedThisLevel = 0;
        velocityY = 0;
        hoverAngle = 0;
        bird.reset();
        pipes.clear();
        coins.clear();
        showNotEnoughCoins = false;
        state = State.READY;
        // spawn timers start only on next SPACE press
    }

    void doContinueLevel() {
        coinsCollected -= CONTINUE_COST[currentLevel - 1];
        pipePairsThisLevel = 0;
        coinsSpawnedThisLevel = 0;
        velocityY = 0;
        hoverAngle = 0;
        bird.reset();
        pipes.clear();
        coins.clear();
        showNotEnoughCoins = false;
        state = State.READY;
    }

    // ════════════════════════════════════════════════════════════════════════════
    // ActionListener — 60 fps tick
    // ════════════════════════════════════════════════════════════════════════════

    @Override
    public void actionPerformed(ActionEvent e) {
        switch (state) {
            case READY -> hoverAngle += 0.07;
            case RUNNING -> move();
            case LEVEL_COMPLETE -> {
                if (System.currentTimeMillis() - levelCompleteTime >= 1500)
                    advanceLevel();
            }
            case WINNER -> updateConfetti();
            default -> {
            }
        }
        repaint();
    }

    // ════════════════════════════════════════════════════════════════════════════
    // KeyListener
    // ════════════════════════════════════════════════════════════════════════════

    @Override
    public void keyPressed(KeyEvent e) {
        int k = e.getKeyCode();

        // SPACE — start (READY) or flap (RUNNING)
        if (k == KeyEvent.VK_SPACE) {
            if (state == State.READY) {
                state = State.RUNNING;
                velocityY = FLAP_VY;
                startSpawnTimers(currentLevel);
                startBgMusic(); // begin looping background music
            } else if (state == State.RUNNING) {
                velocityY = FLAP_VY;
            }
        }

        // C — continue (GAME_OVER, Level 2+)
        if (k == KeyEvent.VK_C && state == State.GAME_OVER && currentLevel >= 2) {
            int cost = CONTINUE_COST[currentLevel - 1];
            if (coinsCollected >= cost) {
                doContinueLevel();
            } else {
                showNotEnoughCoins = true;
                repaint();
            }
        }

        // R — full restart
        if (k == KeyEvent.VK_R && (state == State.GAME_OVER || state == State.WINNER)) {
            resetForLevel(true);
        }
    }

    @Override
    public void keyTyped(KeyEvent e) {
    }

    @Override
    public void keyReleased(KeyEvent e) {
    }

    @Override
    public void mouseClicked(MouseEvent e) {
    }

    @Override
    public void mousePressed(MouseEvent e) {
        int tapY = e.getY();
        
        if (state == State.READY || state == State.RUNNING) {
            if (state == State.READY) {
                state = State.RUNNING;
                velocityY = FLAP_VY;
                startSpawnTimers(currentLevel);
                startBgMusic();
            } else if (state == State.RUNNING) {
                velocityY = FLAP_VY;
            }
        } else if (state == State.GAME_OVER) {
            int cost = CONTINUE_COST[currentLevel - 1];
            boolean canContinue = (currentLevel >= 2 && coinsCollected >= cost);
            int restartThresholdY = H / 2 + 40;
            
            if (tapY > restartThresholdY) {
                resetForLevel(true);
            } else if (canContinue) {
                doContinueLevel();
            } else if (currentLevel >= 2) {
                showNotEnoughCoins = true;
                repaint();
            } else {
                resetForLevel(true);
            }
        } else if (state == State.WINNER) {
            resetForLevel(true);
        }
    }

    @Override
    public void mouseReleased(MouseEvent e) {
    }

    @Override
    public void mouseEntered(MouseEvent e) {
    }

    @Override
    public void mouseExited(MouseEvent e) {
    }

    // ════════════════════════════════════════════════════════════════════════════
    // ⑤ Sound — pre-load Clip at startup, replay by resetting frame position
    // Runs in a background thread so playback never stalls the game loop.
    // Handles missing / unsupported files silently.
    // ════════════════════════════════════════════════════════════════════════════

    /** Start background music looping continuously. */
    private void startBgMusic() {
        if (bgMusicClip == null)
            return;
        new Thread(() -> {
            try {
                bgMusicClip.stop();
                bgMusicClip.setFramePosition(0);
                bgMusicClip.loop(Clip.LOOP_CONTINUOUSLY);
            } catch (Exception ignored) {
            }
        }).start();
    }

    /** Stop background music immediately. */
    private void stopBgMusic() {
        if (bgMusicClip == null)
            return;
        new Thread(() -> {
            try {
                bgMusicClip.stop();
            } catch (Exception ignored) {
            }
        }).start();
    }

    private Clip loadClip(String filename) {
        try {
            java.net.URL url = getClass().getResource(filename);
            if (url == null)
                return null;
            AudioInputStream ais = AudioSystem.getAudioInputStream(url);
            Clip clip = AudioSystem.getClip();
            clip.open(ais);
            return clip;
        } catch (Exception ex) {
            return null; // graceful no-op: game runs fine without sound
        }
    }

    private void playClip(Clip clip) {
        if (clip == null)
            return;
        new Thread(() -> {
            try {
                clip.stop();
                clip.setFramePosition(0);
                clip.start();
            } catch (Exception ignored) {
            }
        }).start();
    }

    // ════════════════════════════════════════════════════════════════════════════
    // Image loaders
    // ════════════════════════════════════════════════════════════════════════════

    private Image loadRequired(String filename) {
        java.net.URL url = getClass().getResource(filename);
        if (url == null)
            throw new IllegalArgumentException(
                    "Required asset missing: " + filename
                            + " — place it in the same folder as the .class files");
        return new ImageIcon(url).getImage();
    }
}