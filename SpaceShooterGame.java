import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Path2D;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Random;
import java.util.Set;

public class SpaceShooterGame {

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            JFrame frame = new JFrame("2D Space Shooter - Swing/AWT + BFS");
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setResizable(false);

            GamePanel panel = new GamePanel();
            frame.add(panel);
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);

            panel.requestFocusInWindow();
        });
    }
}

class GamePanel extends JPanel implements ActionListener {
    // Dimensions
    static final int CELL = 32;
    static final int GRID_COLS = 25;      // playable map width in cells
    static final int GRID_ROWS = 20;      // playable map height in cells
    static final int GAME_W = GRID_COLS * CELL;
    static final int GAME_H = GRID_ROWS * CELL;
    static final int UI_W = 240;
    static final int PANEL_W = GAME_W + UI_W;
    static final int PANEL_H = GAME_H;

    // Timing
    private final Timer timer = new Timer(16, this); // ~60 FPS
    private int tick = 0;
    private int lastEnemySpawnTick = -9999;
    private int lastShotTick = -9999;

    // Game state
    private Player player;
    private final List<Enemy> enemies = new ArrayList<>();
    private final List<Bullet> bullets = new ArrayList<>();
    private final List<Bullet> enemyBullets = new ArrayList<>();
    private final List<Obstacle> obstacles = new ArrayList<>();
    private boolean[][] blocked; // grid blocked by obstacles
    private final Random random = new Random();
    private final Set<Integer> keysDown = new HashSet<>();

    private int score = 0;
    private int level = 1;
    private boolean paused = false;
    private boolean gameOver = false;

    // Input
    private boolean up, down, left, right, shooting;
    private int lastEnemyShotTick = -9999;

    public GamePanel() {
        setPreferredSize(new Dimension(PANEL_W, PANEL_H));
        setBackground(Color.BLACK);
        setFocusable(true);
        setupKeyboardInput();

        initGame();
        timer.start();
    }

    private void setupKeyboardInput() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(event -> {
            synchronized (keysDown) {
                if (event.getID() == KeyEvent.KEY_PRESSED) {
                    keysDown.add(event.getKeyCode());
                } else if (event.getID() == KeyEvent.KEY_RELEASED) {
                    keysDown.remove(event.getKeyCode());
                }
            }
            return false;
        });

        InputMap inputMap = getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actionMap = getActionMap();

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_P, 0, false), "togglePause");
        actionMap.put("togglePause", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (!gameOver) {
                    paused = !paused;
                }
            }
        });

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_R, 0, false), "restartGame");
        actionMap.put("restartGame", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                initGame();
            }
        });
    }

    private boolean isDown(int keyCode) {
        synchronized (keysDown) {
            return keysDown.contains(keyCode);
        }
    }

    private void refreshInputState() {
        up = isDown(KeyEvent.VK_W) || isDown(KeyEvent.VK_UP);
        down = isDown(KeyEvent.VK_S) || isDown(KeyEvent.VK_DOWN);
        left = isDown(KeyEvent.VK_A) || isDown(KeyEvent.VK_LEFT);
        right = isDown(KeyEvent.VK_D) || isDown(KeyEvent.VK_RIGHT);
        shooting = isDown(KeyEvent.VK_SPACE);
    }

    private void initGame() {
        score = 0;
        level = 1;
        paused = false;
        gameOver = false;

        bullets.clear();
        enemyBullets.clear();
        enemies.clear();
        obstacles.clear();
        synchronized (keysDown) {
            keysDown.clear();
        }

        player = new Player(
                GAME_W / 2 - 14,
                GAME_H - CELL * 2,
                28,
                28,
                3.2,
                5
        );

        generateObstacles();
        tick = 0;
        lastEnemySpawnTick = -9999;
        lastShotTick = -9999;
        lastEnemyShotTick = -9999;
    }

    private void generateObstacles() {
        blocked = new boolean[GRID_ROWS][GRID_COLS];
        int count = 18;

        // Keep area around player and top spawn somewhat clear
        Rectangle playerSafe = new Rectangle(player.x - 2 * CELL, player.y - 2 * CELL, 5 * CELL, 5 * CELL);
        Rectangle topSafe = new Rectangle(0, 0, GAME_W, CELL * 3);

        for (int i = 0; i < count; i++) {
            int tries = 0;
            while (tries++ < 200) {
                int c = random.nextInt(GRID_COLS);
                int r = random.nextInt(GRID_ROWS);
                if (blocked[r][c]) continue;

                Rectangle cellRect = new Rectangle(c * CELL, r * CELL, CELL, CELL);
                if (cellRect.intersects(playerSafe) || cellRect.intersects(topSafe)) continue;

                obstacles.add(new Obstacle(c, r * CELL, CELL));
                break;
            }
        }
        rebuildBlockedGrid();
    }

    private void rebuildBlockedGrid() {
        for (int r = 0; r < GRID_ROWS; r++) {
            Arrays.fill(blocked[r], false);
        }
        for (Obstacle ob : obstacles) {
            int row = ob.gridRow();
            int col = ob.col;
            if (row >= 0 && row < GRID_ROWS && col >= 0 && col < GRID_COLS) {
                blocked[row][col] = true;
            }
        }
    }

    private void updateObstacles() {
        // Keep obstacle flow synchronized with enemy movement feel.
        double obstacleSpeed = 1.6 + level * 0.08;
        for (Obstacle ob : obstacles) {
            ob.update(obstacleSpeed, GRID_COLS, GAME_H, random);
        }
        rebuildBlockedGrid();
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        refreshInputState();
        if (!paused && !gameOver) {
            updateGame();
        }
        repaint();
    }

    private void updateGame() {
        tick++;
        // Level from score
        level = 1 + score / 10;

        // Moving asteroid field
        updateObstacles();

        // Player movement
        double dx = 0, dy = 0;
        if (up) dy -= player.speed;
        if (down) dy += player.speed;
        if (left) dx -= player.speed;
        if (right) dx += player.speed;
        player.move(dx, dy, blocked, CELL, GAME_W, GAME_H);

        // Shooting (rate-limited)
        if (shooting) {
            int shootIntervalTicks = 5; // consistent autofire while held
            if (tick - lastShotTick >= shootIntervalTicks) {
                bullets.add(new Bullet(player.x + player.w / 2 - 3, player.y - 14, 6, 16, 10.0));
                lastShotTick = tick;
            }
        }

        // Spawn enemies
        spawnEnemies();
        enemyShoot();

        // Update bullets
        Iterator<Bullet> bIt = bullets.iterator();
        while (bIt.hasNext()) {
            Bullet b = bIt.next();
            b.update();
            if (b.y + b.h < 0) bIt.remove();
        }
        Iterator<Bullet> ebIt = enemyBullets.iterator();
        while (ebIt.hasNext()) {
            Bullet b = ebIt.next();
            b.update(player);
            if (b.y >= GAME_H || b.x + b.w < 0 || b.x > GAME_W) ebIt.remove();
        }

        // Update enemies (BFS pathfinding each few ticks)
        for (Enemy enemy : enemies) {
            enemy.updateTowardsPlayer(player, blocked, CELL, GRID_COLS, GRID_ROWS);
        }
        enemies.removeIf(enemy -> enemy.y > GAME_H - CELL);

        // Bullet collisions
        List<Enemy> deadEnemies = new ArrayList<>();
        List<Bullet> spentBullets = new ArrayList<>();
        List<Bullet> spentEnemyBullets = new ArrayList<>();
        List<Obstacle> brokenObstacles = new ArrayList<>();

        for (Bullet b : bullets) {
            Rectangle br = b.getBounds();
            for (Enemy enemy : enemies) {
                if (br.intersects(enemy.getBounds())) {
                    deadEnemies.add(enemy);
                    spentBullets.add(b);
                    score++;
                    break;
                }
            }
            if (spentBullets.contains(b)) {
                continue;
            }
            for (Bullet enemyBullet : enemyBullets) {
                if (br.intersects(enemyBullet.getBounds())) {
                    spentBullets.add(b);
                    spentEnemyBullets.add(enemyBullet);
                    break;
                }
            }
            if (spentBullets.contains(b)) {
                continue;
            }
            for (Obstacle obstacle : obstacles) {
                if (br.intersects(obstacle.getBounds())) {
                    spentBullets.add(b);
                    brokenObstacles.add(obstacle);
                    break;
                }
            }
        }
        enemies.removeAll(deadEnemies);
        bullets.removeAll(spentBullets);
        enemyBullets.removeAll(spentEnemyBullets);
        for (Obstacle obstacle : brokenObstacles) {
            obstacle.respawn(GRID_COLS, GAME_H, random);
        }
        rebuildBlockedGrid();

        // Enemy-player collisions
        Iterator<Enemy> eIt = enemies.iterator();
        while (eIt.hasNext()) {
            Enemy enemy = eIt.next();
            if (enemy.getBounds().intersects(player.getBounds())) {
                player.hp--;
                eIt.remove();
                if (player.hp <= 0) {
                    gameOver = true;
                    paused = false;
                    break;
                }
            }
        }

        Iterator<Bullet> hitIt = enemyBullets.iterator();
        while (hitIt.hasNext()) {
            Bullet b = hitIt.next();
            if (b.getBounds().intersects(player.getBounds())) {
                player.hp--;
                hitIt.remove();
                if (player.hp <= 0) {
                    gameOver = true;
                    paused = false;
                    break;
                }
            }
        }
    }

    private void spawnEnemies() {
        int intervalTicks = Math.max(24, 80 - level * 4);

        if (tick - lastEnemySpawnTick >= intervalTicks) {
            int attempts = 40;
            while (attempts-- > 0) {
                int col = random.nextInt(GRID_COLS);
                int row = 0;
                if (blocked[row][col]) continue;

                int size = 34;
                int x = col * CELL + CELL / 2 - size / 2;
                int y = 6;
                enemies.add(new Enemy(x, y, size, size, 1.6 + level * 0.08));
                break;
            }
            lastEnemySpawnTick = tick;
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g.create();

        // Antialias
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        // Play area background
        g2.setColor(new Color(8, 8, 20));
        g2.fillRect(0, 0, GAME_W, GAME_H);

        // Grid
        g2.setColor(new Color(30, 30, 45));
        for (int c = 0; c <= GRID_COLS; c++) {
            int x = c * CELL;
            g2.drawLine(x, 0, x, GAME_H);
        }
        for (int r = 0; r <= GRID_ROWS; r++) {
            int y = r * CELL;
            g2.drawLine(0, y, GAME_W, y);
        }

        // Obstacles: gray rectangles
        for (Obstacle ob : obstacles) ob.draw(g2);

        // Bullets
        for (Bullet b : bullets) b.draw(g2);
        for (Bullet b : enemyBullets) b.draw(g2);

        // Enemies
        for (Enemy e : enemies) e.draw(g2);

        // Player: blue triangle
        player.draw(g2);

        // Side UI
        drawUI(g2);

        // Pause / Game Over overlay
        if (paused) {
            drawCenterText(g2, "PAUSED", Color.WHITE);
        }
        if (gameOver) {
            drawCenterText(g2, "GAME OVER - Press R to Restart", Color.PINK);
        }

        g2.dispose();
    }

    private void drawUI(Graphics2D g2) {
        int x0 = GAME_W;
        g2.setColor(new Color(20, 20, 28));
        g2.fillRect(x0, 0, UI_W, GAME_H);

        g2.setColor(Color.DARK_GRAY);
        g2.drawLine(x0, 0, x0, GAME_H);

        g2.setColor(Color.WHITE);
        g2.setFont(new Font("SansSerif", Font.BOLD, 20));
        g2.drawString("STATUS", x0 + 20, 35);

        g2.setFont(new Font("SansSerif", Font.PLAIN, 18));
        g2.drawString("Score: " + score, x0 + 20, 75);
        g2.drawString("HP: " + hearts(player.hp, 5), x0 + 20, 105);
        g2.drawString("Level: " + level, x0 + 20, 135);

        g2.setFont(new Font("SansSerif", Font.BOLD, 17));
        g2.drawString("CONTROLS", x0 + 20, 190);

        g2.setFont(new Font("Monospaced", Font.PLAIN, 14));
        g2.drawString("Move : WASD / Arrows", x0 + 20, 220);
        g2.drawString("Shoot: SPACE", x0 + 20, 245);
        g2.drawString("Pause: P", x0 + 20, 270);
        g2.drawString("Reset: R", x0 + 20, 295);

        g2.setColor(new Color(180, 180, 180));
        g2.drawString("Enemy AI: BFS Grid Path", x0 + 20, 340);
    }

    private void enemyShoot() {
        if (enemies.isEmpty()) return;
        int intervalTicks = Math.max(22, 62 - level * 3);
        if (tick - lastEnemyShotTick < intervalTicks) return;

        Enemy shooter = enemies.get(random.nextInt(enemies.size()));
        int bx = shooter.x + shooter.w / 2 - 4;
        int by = shooter.y + shooter.h;
        enemyBullets.add(Bullet.createEnemyBullet(bx, by, player));
        lastEnemyShotTick = tick;
    }

    private String hearts(int hp, int maxHp) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < maxHp; i++) {
            sb.append(i < hp ? "\u2665" : "\u2661");
        }
        return sb.toString();
    }

    private void drawCenterText(Graphics2D g2, String text, Color color) {
        g2.setFont(new Font("SansSerif", Font.BOLD, 28));
        FontMetrics fm = g2.getFontMetrics();
        int tx = (GAME_W - fm.stringWidth(text)) / 2;
        int ty = GAME_H / 2;
        g2.setColor(new Color(0, 0, 0, 150));
        g2.fillRect(tx - 15, ty - 35, fm.stringWidth(text) + 30, 50);
        g2.setColor(color);
        g2.drawString(text, tx, ty);
    }

}

// ---------- Entities ----------

abstract class Entity {
    int x, y, w, h;

    Entity(int x, int y, int w, int h) {
        this.x = x; this.y = y; this.w = w; this.h = h;
    }

    Rectangle getBounds() {
        return new Rectangle(x, y, w, h);
    }

    abstract void draw(Graphics2D g2);
}

class Player extends Entity {
    final double speed;
    int hp;

    Player(int x, int y, int w, int h, double speed, int hp) {
        super(x, y, w, h);
        this.speed = speed;
        this.hp = hp;
    }

    void move(double dx, double dy, boolean[][] blocked, int cell, int maxW, int maxH) {
        if (dx != 0 && dy != 0) {
            double inv = 1.0 / Math.sqrt(2);
            dx *= inv;
            dy *= inv;
        }

        // X move
        int nx = (int) Math.round(x + dx);
        if (!collidesWithBlocked(nx, y, blocked, cell)) x = nx;

        // Y move
        int ny = (int) Math.round(y + dy);
        if (!collidesWithBlocked(x, ny, blocked, cell)) y = ny;

        // Clamp to play area
        x = Math.max(0, Math.min(maxW - w, x));
        y = Math.max(0, Math.min(maxH - h, y));
    }

    private boolean collidesWithBlocked(int nx, int ny, boolean[][] blocked, int cell) {
        Rectangle r = new Rectangle(nx, ny, w, h);

        int c0 = Math.max(0, r.x / cell);
        int c1 = Math.min(blocked[0].length - 1, (r.x + r.width - 1) / cell);
        int r0 = Math.max(0, r.y / cell);
        int r1 = Math.min(blocked.length - 1, (r.y + r.height - 1) / cell);

        for (int rr = r0; rr <= r1; rr++) {
            for (int cc = c0; cc <= c1; cc++) {
                if (blocked[rr][cc]) return true;
            }
        }
        return false;
    }

    int centerX() { return x + w / 2; }
    int centerY() { return y + h / 2; }

    @Override
    void draw(Graphics2D g2) {
        Path2D hull = new Path2D.Double();
        hull.moveTo(x + w / 2.0, y);
        hull.lineTo(x + 4, y + h - 6);
        hull.lineTo(x + 10, y + h - 2);
        hull.lineTo(x + w / 2.0, y + h - 10);
        hull.lineTo(x + w - 10, y + h - 2);
        hull.lineTo(x + w - 4, y + h - 6);
        hull.closePath();

        g2.setColor(new Color(75, 180, 255));
        g2.fill(hull);
        g2.setColor(new Color(170, 235, 255));
        g2.fillOval(x + w / 2 - 5, y + 7, 10, 10);
        g2.setColor(new Color(40, 120, 210));
        g2.fillRect(x + 3, y + h - 8, 7, 4);
        g2.fillRect(x + w - 10, y + h - 8, 7, 4);
        g2.setColor(Color.WHITE);
        g2.draw(hull);
    }
}

class Enemy extends Entity {
    private final double speed;
    private List<Point> pathCells = Collections.emptyList();
    private int pathIndex = 0;
    private int repathCooldown = 0;

    Enemy(int x, int y, int w, int h, double speed) {
        super(x, y, w, h);
        this.speed = speed;
    }

    void updateTowardsPlayer(Player player, boolean[][] blocked, int cell, int cols, int rows) {
        int myCol = clamp((x + w / 2) / cell, 0, cols - 1);
        int myRow = clamp((y + h / 2) / cell, 0, rows - 1);
        int pCol = clamp(player.centerX() / cell, 0, cols - 1);
        int pRow = clamp(player.centerY() / cell, 0, rows - 1);

        if (y < cell / 2) {
            y += Math.max(1, (int) Math.round(speed));
            return;
        }

        // Recompute BFS path periodically or if path exhausted
        if (repathCooldown <= 0 || pathIndex >= pathCells.size()) {
            pathCells = BFS.findPath(blocked, myRow, myCol, pRow, pCol);
            pathIndex = 0;
            repathCooldown = 10; // ~every 10 frames
        } else {
            repathCooldown--;
        }

        // Follow one path step continuously
        if (!pathCells.isEmpty() && pathIndex < pathCells.size()) {
            Point target = pathCells.get(pathIndex);
            int tx = target.x * cell + cell / 2 - w / 2;
            int ty = target.y * cell + cell / 2 - h / 2;

            double dx = tx - x;
            double dy = ty - y;
            double minDown = Math.max(1.0, speed * 0.9);
            dy = Math.max(dy, minDown);
            double maxSide = dy * 0.75;
            dx = clampDouble(dx, -maxSide, maxSide);
            double dist = Math.hypot(dx, dy);

            if (dist < speed + 0.5) {
                int targetStepX = tx - x;
                if (Math.abs(targetStepX) > 1) {
                    x += targetStepX > 0 ? 1 : -1;
                } else {
                    x = tx;
                }
                y += Math.max(1, (int) Math.round(minDown));
                pathIndex++;
            } else if (dist > 0) {
                int stepY = Math.max(1, (int) Math.round(speed * dy / dist));
                int stepX = (int) Math.round(speed * dx / dist);
                if (stepX == 0 && Math.abs(dx) > 0.8) {
                    stepX = dx > 0 ? 1 : -1;
                }
                if (Math.abs(stepX) > stepY) {
                    stepX = stepY * Integer.signum(stepX);
                }
                x += stepX;
                y += stepY;
            }
        }
    }

    private double clampDouble(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    @Override
    void draw(Graphics2D g2) {
        Path2D hull = new Path2D.Double();
        hull.moveTo(x + w / 2.0, y + h);
        hull.lineTo(x + 3, y + 8);
        hull.lineTo(x + 10, y + 2);
        hull.lineTo(x + w / 2.0, y + 12);
        hull.lineTo(x + w - 10, y + 2);
        hull.lineTo(x + w - 3, y + 8);
        hull.closePath();

        g2.setColor(new Color(255, 80, 80));
        g2.fill(hull);
        g2.setColor(new Color(255, 210, 120));
        g2.fillOval(x + w / 2 - 5, y + h - 15, 10, 10);
        g2.setColor(new Color(180, 30, 30));
        g2.fillRect(x + 4, y + 6, 8, 4);
        g2.fillRect(x + w - 12, y + 6, 8, 4);
        g2.setColor(Color.WHITE);
        g2.draw(hull);
    }
}

class Bullet extends Entity {
    private final double speed;
    private final boolean upward;
    private final boolean homing;
    private double preciseX;
    private double preciseY;
    private double vx;
    private double vy;

    Bullet(int x, int y, int w, int h, double speed) {
        this(x, y, w, h, speed, true, false, 0.0, -speed);
    }

    Bullet(int x, int y, int w, int h, double speed, boolean upward) {
        this(x, y, w, h, speed, upward, false, 0.0, upward ? -speed : speed);
    }

    Bullet(int x, int y, int w, int h, double speed, boolean upward, boolean homing, double vx, double vy) {
        super(x, y, w, h);
        this.speed = speed;
        this.upward = upward;
        this.homing = homing;
        this.preciseX = x;
        this.preciseY = y;
        this.vx = vx;
        this.vy = vy;
    }

    static Bullet createEnemyBullet(int x, int y, Player player) {
        double dx = player.centerX() - x;
        double dy = player.centerY() - y;
        double dist = Math.max(1.0, Math.hypot(dx, dy));
        double speed = 4.6;
        double vy = Math.max(speed * 0.85, speed * dy / dist);
        double vx = speed * dx / dist;
        double maxSide = vy * 0.7;
        vx = Math.max(-maxSide, Math.min(maxSide, vx));
        return new Bullet(x, y, 8, 14, speed, false, true, vx, vy);
    }

    void update() {
        if (upward) {
            preciseY -= speed;
        } else {
            preciseY += speed;
        }
        x = (int) Math.round(preciseX);
        y = (int) Math.round(preciseY);
    }

    void update(Player player) {
        if (!homing) {
            update();
            return;
        }

        double dx = player.centerX() - preciseX;
        double dy = player.centerY() - preciseY;
        double dist = Math.max(1.0, Math.hypot(dx, dy));
        double desiredVy = Math.max(speed * 0.85, speed * dy / dist);
        double desiredVx = speed * dx / dist;
        double maxSide = desiredVy * 0.7;
        desiredVx = Math.max(-maxSide, Math.min(maxSide, desiredVx));

        vx = vx * 0.9 + desiredVx * 0.1;
        vy = vy * 0.9 + desiredVy * 0.1;
        vy = Math.max(speed * 0.75, vy);
        double currentMaxSide = vy * 0.7;
        vx = Math.max(-currentMaxSide, Math.min(currentMaxSide, vx));

        preciseX += vx;
        preciseY += vy;
        x = (int) Math.round(preciseX);
        y = (int) Math.round(preciseY);
    }

    @Override
    void draw(Graphics2D g2) {
        g2.setColor(upward ? new Color(255, 230, 90) : new Color(255, 150, 90));
        g2.fillOval(x, y, w, h);
        g2.setColor(upward ? new Color(255, 255, 180) : new Color(255, 210, 170));
        g2.fillOval(x + 2, y + 2, Math.max(2, w - 4), Math.max(3, h - 6));
    }
}

class Obstacle {
    int col;
    double y;
    final int cell;

    Obstacle(int col, double y, int cell) {
        this.col = col;
        this.y = y;
        this.cell = cell;
    }

    int gridRow() {
        return (int) Math.floor((y + cell * 0.5) / cell);
    }

    Rectangle getBounds() {
        return new Rectangle(col * cell + 4, (int) Math.round(y) + 3, cell - 8, cell - 6);
    }

    void update(double speed, int cols, int gameH, Random random) {
        y += speed;
        if (y >= gameH) {
            respawn(cols, gameH, random);
        }
    }

    void respawn(int cols, int gameH, Random random) {
        y = -cell - random.nextInt(Math.max(1, gameH / 3));
        col = random.nextInt(cols);
    }

    void draw(Graphics2D g2) {
        int px = col * cell;
        int py = (int) Math.round(y);
        int[] xs = {px + 4, px + 12, px + 24, px + 28, px + 20, px + 9};
        int[] ys = {py + 10, py + 3, py + 6, py + 18, py + 28, py + 24};
        g2.setColor(new Color(115, 115, 125));
        g2.fillPolygon(xs, ys, xs.length);
        g2.setColor(new Color(80, 80, 90));
        g2.drawPolygon(xs, ys, xs.length);
        g2.fillOval(px + 10, py + 10, 5, 5);
    }
}

// ---------- BFS Pathfinding ----------

class BFS {
    // Returns path in (col,row) points excluding start, including goal when reachable.
    public static List<Point> findPath(boolean[][] blocked, int sr, int sc, int tr, int tc) {
        int rows = blocked.length;
        int cols = blocked[0].length;

        List<Point> empty = Collections.emptyList();
        if (!inBounds(sr, sc, rows, cols) || !inBounds(tr, tc, rows, cols)) return empty;
        if (blocked[sr][sc] || blocked[tr][tc]) return empty;
        if (sr == tr && sc == tc) return empty;

        boolean[][] vis = new boolean[rows][cols];
        int[][] pr = new int[rows][cols];
        int[][] pc = new int[rows][cols];
        for (int r = 0; r < rows; r++) {
            Arrays.fill(pr[r], -1);
            Arrays.fill(pc[r], -1);
        }

        ArrayDeque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{sr, sc});
        vis[sr][sc] = true;

        int[] dr = {-1, 1, 0, 0};
        int[] dc = {0, 0, -1, 1};

        boolean found = false;
        while (!q.isEmpty()) {
            int[] cur = q.poll();
            int r = cur[0], c = cur[1];

            if (r == tr && c == tc) {
                found = true;
                break;
            }

            for (int i = 0; i < 4; i++) {
                int nr = r + dr[i];
                int nc = c + dc[i];
                if (!inBounds(nr, nc, rows, cols)) continue;
                if (vis[nr][nc] || blocked[nr][nc]) continue;

                vis[nr][nc] = true;
                pr[nr][nc] = r;
                pc[nr][nc] = c;
                q.add(new int[]{nr, nc});
            }
        }

        if (!found) return empty;

        LinkedList<Point> rev = new LinkedList<>();
        int cr = tr, cc = tc;

        while (!(cr == sr && cc == sc)) {
            rev.addFirst(new Point(cc, cr)); // Point(x=col, y=row)
            int rr = pr[cr][cc];
            int rc = pc[cr][cc];
            cr = rr;
            cc = rc;
        }

        return rev;
    }

    private static boolean inBounds(int r, int c, int rows, int cols) {
        return r >= 0 && r < rows && c >= 0 && c < cols;
    }
}
