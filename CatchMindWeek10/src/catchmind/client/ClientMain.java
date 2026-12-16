package catchmind.client;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.UnsupportedAudioFileException;
import javax.sound.sampled.LineUnavailableException;
import javax.swing.*;
import javax.swing.border.*;
import javax.swing.table.DefaultTableModel;

/** 임규민 담당: 기본 화면, 로컬 그림판, TCP 접속과 채팅. */
public class ClientMain extends JFrame {
    private static final int SERVER_PORT = 5000;
    private int round;
    private int scoreRound = -1;
    private boolean matchFinished;
    private final Map<String, Integer> scores = new LinkedHashMap<>();
    private RoundResult lastResult;
    private final List<DrawingSnapshot> drawings = new ArrayList<>();
    private JDialog galleryDialog;
    private final JButton galleryButton = new JButton("이번 판 그림 모아보기");
    private int playerCount;
    private enum Mode {
        CLASSIC("기본 그림 퀴즈"), INK("제한 붓"), RELAY("그림 이어말하기");

        final String label;
        Mode(String label) { this.label = label; }
    }

    private final Map<Mode, JToggleButton> modeButtons = new LinkedHashMap<>();
    private Mode mode = Mode.CLASSIC;
    private String roomHost;
    private boolean relayMatch;
    private int relayId;
    private BufferedImage relayReference;
    private JDialog referenceDialog;
    private final JButton referenceButton = new JButton("이전 그림");
    private final JLabel inkLabel = new JLabel();
    private final JButton relaySubmit = new JButton("그림 제출");
    private final JButton relayResult = new JButton("이어말하기 결과");
    private final List<RelayItem> relayItems = new ArrayList<>();
    private final StringBuilder pictureData = new StringBuilder();
    private int pictureIndex = -1;
    private boolean revealing;
    private String relayOutcome;
    private boolean readySubmitted;
    private boolean active;
    private String drawerName;
    private long roundDeadline;
    private final Timer roundClock = new Timer(200, e -> updateCountdown());
    private final JButton readyButton = new JButton("준비");
    private final JButton clear = new JButton("전체 지우기");
    private final JCheckBox sound = new JCheckBox("효과음", true);
    private static final int DEFAULT_BGM_VOLUME = 25;
    private final JCheckBox bgm = new JCheckBox("BGM", true);
    private final JSlider bgmVolume = new JSlider(0, 100, DEFAULT_BGM_VOLUME);
    private final LobbyMusic lobbyMusic = new LobbyMusic();
    private boolean showingResults;
    private final JLabel game = new JLabel("서버에 접속하세요.");
    private final JLabel promptLabel = new JLabel("제시어");
    private final JLabel prompt = new JLabel();
    private final JTextField guessInput = new JTextField();
    private final JButton guessButton = new JButton("정답 제출");
    private final JLabel guessHint = new JLabel("라운드 대기 중");
    private final Timer answerTimer = new Timer(5000, e ->
            showPrompt("제시어", "다음 라운드를 기다리는 중", false));
    private static final Color NAVY = new Color(21, 52, 109);
    private static final Color BLUE = new Color(45, 126, 204);
    private static final Color PALE = new Color(218, 240, 255);
    private static final Color RESULT_NAVY = new Color(14, 31, 79);
    private static final Color RESULT_BLUE = new Color(22, 52, 109);
    private static final Color RESULT_ROW = new Color(43, 78, 147);
    private static final Color RESULT_BORDER = new Color(93, 145, 215);
    private static final Color RESULT_INK = new Color(245, 249, 255);
    private static final Color RESULT_MUTED = new Color(198, 224, 255);
    private static final Color RESULT_CYAN = new Color(146, 235, 255);
    private static final Color RESULT_GOLD = new Color(255, 224, 110);
    private static final Color RESULT_PINK = new Color(255, 170, 197);
    private static final Color RESULT_LAVENDER = new Color(196, 213, 255);
    private final JTextField host = new JTextField("127.0.0.1", 10);
    private final JTextField nickname = new JTextField("규민", 7);
    private final JButton connect = new JButton("접속하기");
    private final JLabel status = new JLabel("접속 전 · 그림판을 먼저 사용해 보세요");
    private final JTextArea chat = new JTextArea();
    private final JTextField input = new JTextField();
    private final JButton send = new JButton("보내기");
    private final JLabel[] names = new JLabel[4];
    private final JLabel[] badges = new JLabel[4];
    private final JLabel[] scoreLabels = new JLabel[4];
    private final CardLayout viewLayout = new CardLayout();
    private final JPanel views = new JPanel(viewLayout);
    private final JButton resultButton = new JButton("결과 보기");
    private final JLabel resultHeading = new JLabel("라운드 결과");
    private final JLabel resultSummary = new JLabel();
    private final JLabel resultScoreStatus = new JLabel("서버 점수 대기 중");
    private final JLabel resultAnswer = new JLabel();
    private final JPanel standingRows = new JPanel();
    private final JPanel standings = new JPanel(new BorderLayout(0, 8));
    private final JPanel scoreRules = new JPanel(new FlowLayout(FlowLayout.LEFT, 9, 7));
    private final DefaultTableModel resultTable = new DefaultTableModel(new String[]{"순위", "참가자", "누적 점수"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
            return false;
        }
    };
    private final Board board = new Board();
    private final ExecutorService sender = Executors.newSingleThreadExecutor();
    private volatile Socket socket;
    private volatile DataOutputStream out;

    public ClientMain() {
        super("캐치캐치 · 그림으로 말해요!");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        JPanel root = new JPanel(new BorderLayout(10, 8));
        root.setBackground(BLUE);
        root.setBorder(new EmptyBorder(10, 12, 8, 12));
        setContentPane(root);

        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        JLabel logo = new JLabel("CATCH CATCH");
        logo.setFont(new Font("SansSerif", Font.BOLD, 29));
        logo.setForeground(new Color(255, 234, 107));
        top.add(logo, BorderLayout.WEST);
        JPanel login = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        login.setOpaque(false);
        login.add(new JLabel("서버")); login.add(host);
        login.add(new JLabel("닉네임")); login.add(nickname); login.add(connect);
        login.add(readyButton);
        top.add(login, BorderLayout.EAST);
        root.add(top, BorderLayout.NORTH);
        root.add(playerColumn(0), BorderLayout.WEST);
        root.add(playerColumn(2), BorderLayout.EAST);

        JPanel center = new JPanel(new BorderLayout(0, 6));
        center.setOpaque(false);
        JPanel canvasBox = box();
        canvasBox.setLayout(new BorderLayout(0, 6));
        JPanel promptBar = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 4));
        promptBar.setBackground(new Color(255, 248, 220));
        promptBar.setBorder(BorderFactory.createLineBorder(new Color(239, 209, 132)));
        promptLabel.setFont(new Font("SansSerif", Font.BOLD, 13));
        promptLabel.setOpaque(true);
        promptLabel.setBackground(NAVY);
        promptLabel.setForeground(Color.WHITE);
        promptLabel.setBorder(new EmptyBorder(4, 10, 4, 10));
        promptBar.add(promptLabel);
        promptBar.add(prompt);
        referenceButton.setPreferredSize(new Dimension(128, 62));
        referenceButton.setHorizontalTextPosition(SwingConstants.RIGHT);
        referenceButton.setToolTipText("이전 참가자의 그림 크게 보기");
        referenceButton.setVisible(false);
        referenceButton.addActionListener(e -> showRelayReference());
        promptBar.add(referenceButton);
        answerTimer.setRepeats(false);
        showPrompt("제시어", "라운드를 기다리는 중", false);
        canvasBox.add(promptBar, BorderLayout.NORTH);
        canvasBox.add(board, BorderLayout.CENTER);
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        controls.setOpaque(false);
        Color[] colors = {Color.BLACK, new Color(235,70,80), new Color(45,100,230),
                new Color(40,170,100), new Color(250,190,40), Color.WHITE};
        String[] labels = {"검정", "빨강", "파랑", "초록", "노랑", "지우개"};
        for (int i = 0; i < colors.length; i++) {
            Color color = colors[i];
            JButton b = new JButton();
            b.setPreferredSize(new Dimension(30, 26)); b.setBackground(color);
            b.setOpaque(true); b.setBorder(new LineBorder(NAVY)); b.setToolTipText(labels[i]);
            b.addActionListener(e -> board.color = color); controls.add(b);
        }
        controls.add(new JLabel("굵기"));
        JComboBox<Integer> widths = new JComboBox<>(new Integer[]{2, 4, 8, 12});
        widths.setSelectedItem(4);
        widths.addActionListener(e -> board.width = (Integer) widths.getSelectedItem());
        controls.add(widths);
        board.onDraw = this::sendDraw;
        board.onInkExhausted = () -> board.showInkWarning();
        board.onPenUp = () -> sendRaw("/PEN_UP " + drawingId());
        clear.addActionListener(e -> {
            if (!board.drawingAllowed) return;
            board.previous = null;
            sendRaw("/CLEAR " + drawingId());
        });
        controls.add(clear);
        inkLabel.setForeground(NAVY);
        controls.add(inkLabel);
        relaySubmit.setVisible(false);
        relaySubmit.addActionListener(e -> sendRaw("/RELAY_FINISH_DRAW " + relayId));
        controls.add(relaySubmit);
        canvasBox.add(controls, BorderLayout.SOUTH);
        center.add(canvasBox, BorderLayout.CENTER);

        JPanel conversation = new JPanel(new BorderLayout(0, 6));
        conversation.setOpaque(false); status.setForeground(Color.WHITE);
        conversation.add(status, BorderLayout.NORTH);
        chat.setEditable(false); chat.setLineWrap(true); chat.setWrapStyleWord(true);
        chat.setMargin(new Insets(8, 8, 8, 8));
        JScrollPane scroll = new JScrollPane(chat);
        scroll.setPreferredSize(new Dimension(580, 66));
        conversation.add(scroll, BorderLayout.CENTER);
        JPanel entry = new JPanel(new BorderLayout(6, 0));
        entry.setOpaque(false); entry.add(input); entry.add(send, BorderLayout.EAST);
        entry.setBorder(BorderFactory.createTitledBorder("채팅"));

        JPanel guesses = new JPanel(new BorderLayout(6, 0));
        guesses.setBackground(new Color(255, 248, 220));
        guesses.setBorder(BorderFactory.createTitledBorder("정답 입력"));
        guessHint.setForeground(NAVY);
        JPanel guessActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        guessActions.setOpaque(false);
        guessActions.add(guessHint);
        guessActions.add(guessButton);
        guesses.add(guessInput, BorderLayout.CENTER);
        guesses.add(guessActions, BorderLayout.EAST);
        guessInput.addActionListener(e -> submitGuess());
        guessButton.addActionListener(e -> submitGuess());
        setGuessingAllowed(false, "라운드 대기 중");

        JPanel inputRows = new JPanel(new GridLayout(2, 1, 0, 4));
        inputRows.setOpaque(false);
        inputRows.add(guesses);
        inputRows.add(entry);
        conversation.add(inputRows, BorderLayout.SOUTH);
        center.add(conversation, BorderLayout.SOUTH);
        views.setOpaque(false); // 배경 안칠함(가시성 확보)
        views.add(center, "board");
        views.add(createResultView(), "results");
        root.add(views);
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0));
        footer.setOpaque(false);
        game.setForeground(Color.WHITE);
        sound.setOpaque(false);
        sound.setForeground(Color.WHITE);
        footer.add(sound);
        bgm.setOpaque(false);
        bgm.setForeground(Color.WHITE);
        bgm.addActionListener(e -> updateReadyButton());
        JLabel volumePercent = label(DEFAULT_BGM_VOLUME + "%", 12, Color.WHITE, false);
        volumePercent.setPreferredSize(new Dimension(38, volumePercent.getPreferredSize().height));
        bgmVolume.setPreferredSize(new Dimension(106, bgmVolume.getPreferredSize().height));
        bgmVolume.setOpaque(false);
        bgmVolume.setToolTipText("BGM 음량");
        bgmVolume.getAccessibleContext().setAccessibleName("BGM 음량");
        bgmVolume.addChangeListener(e -> {
            volumePercent.setText(bgmVolume.getValue() + "%");
            updateReadyButton();
        });
        JPanel musicControls = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        musicControls.setOpaque(false);
        musicControls.add(bgm);
        musicControls.add(bgmVolume);
        musicControls.add(volumePercent);
        footer.add(musicControls);
        footer.add(resultButton);
        footer.add(game);
        JPanel modes = new JPanel(new FlowLayout(FlowLayout.LEFT, 7, 2));
        modes.setOpaque(false);
        modes.add(label("게임 모드", 13, Color.WHITE, true));
        ButtonGroup modeGroup = new ButtonGroup();
        for (Mode option : Mode.values()) {
            JToggleButton button = new JToggleButton(option.label);
            modeGroup.add(button);
            button.setEnabled(false);
            button.setSelected(option == mode);
            button.addActionListener(e -> {
                modeButtons.get(mode).setSelected(true);
                sendRaw("/MODE " + option.name());
            });
            modeButtons.put(option, button);
            modes.add(button);
        }
        JPanel bottom = new JPanel(new GridLayout(2, 1, 0, 1));
        bottom.setOpaque(false);
        bottom.add(modes);
        bottom.add(footer);
        root.add(bottom, BorderLayout.SOUTH);
        readyButton.setEnabled(false);
        clear.setEnabled(false);
        readyButton.addActionListener(e -> {
            readySubmitted = true;
            updateReadyButton();
            sendRaw("/READY");
        });
        input.setEnabled(false); send.setEnabled(false);
        connect.addActionListener(e -> connect());
        send.addActionListener(e -> sendChat()); input.addActionListener(e -> sendChat());
        addWindowListener(new WindowAdapter() {
            public void windowClosing(WindowEvent e) {
                lobbyMusic.close();
                close(socket);
                sender.shutdownNow();
            }
        });
        pack();
        Rectangle usableScreen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setMinimumSize(new Dimension(Math.min(790, usableScreen.width), Math.min(520, usableScreen.height)));
        setSize(Math.min(getWidth(), usableScreen.width), Math.min(getHeight(), usableScreen.height));
        setLocation(usableScreen.x + (usableScreen.width - getWidth()) / 2,
                usableScreen.y + (usableScreen.height - getHeight()) / 2);
    }

    private JPanel createResultView() {
        JPanel panel = new Surface(new BorderLayout(0, 12), RESULT_BLUE, RESULT_BORDER, 22);
        panel.setBorder(new EmptyBorder(14, 16, 13, 16));
        JPanel hero = new Surface(new BorderLayout(15, 0), new Color(35, 93, 169), new Color(105, 182, 239), 18);
        hero.setBorder(new EmptyBorder(12, 15, 12, 15));
        hero.add(new Trophy(), BorderLayout.WEST);
        resultHeading.setFont(font(23, true));
        resultHeading.setForeground(RESULT_INK);
        resultSummary.setFont(font(13, true));
        resultSummary.setForeground(RESULT_CYAN);
        resultAnswer.setFont(font(17, true));
        resultAnswer.setForeground(RESULT_GOLD);
        JPanel labels = new JPanel(new GridLayout(3, 1, 0, 2));
        labels.setOpaque(false);
        labels.add(resultHeading);
        labels.add(resultSummary);
        labels.add(resultAnswer);
        hero.add(labels, BorderLayout.CENTER);
        panel.add(hero, BorderLayout.NORTH);

        standings.setOpaque(false);
        JPanel rowHeader = new JPanel(new BorderLayout(5, 0));
        rowHeader.setOpaque(false);
        rowHeader.setBorder(new EmptyBorder(0, 4, 0, 4));
        rowHeader.add(label("리더보드", 16, RESULT_INK, true), BorderLayout.WEST);
        resultScoreStatus.setFont(font(11, false));
        resultScoreStatus.setForeground(RESULT_MUTED);
        rowHeader.add(resultScoreStatus, BorderLayout.EAST);
        standings.add(rowHeader, BorderLayout.NORTH);
        standingRows.setLayout(new BoxLayout(standingRows, BoxLayout.Y_AXIS));
        standingRows.setOpaque(false);
        JScrollPane scroll = new JScrollPane(standingRows, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(new EmptyBorder(0, 0, 0, 0));
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        scroll.setPreferredSize(new Dimension(380, 228));
        standings.add(scroll, BorderLayout.CENTER);
        panel.add(standings, BorderLayout.CENTER);
        resultTable.addTableModelListener(e -> refreshStandings());

        JButton back = resultBackButton();
        back.addActionListener(e -> showView(false));
        JPanel actions = new JPanel(new BorderLayout(8, 0));
        actions.setOpaque(false);
        scoreRules.setOpaque(false);
        scoreRules.add(label("정답 +100, +70, +40", 12, RESULT_CYAN, true));
        scoreRules.add(label("오답 -10", 12, RESULT_PINK, true));
        scoreRules.setToolTipText("점수 계산과 반영은 서버에서 처리합니다.");
        actions.add(scoreRules, BorderLayout.CENTER);
        JPanel resultActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        resultActions.setOpaque(false);
        galleryButton.setEnabled(false);
        galleryButton.addActionListener(e -> showGallery());
        resultActions.add(galleryButton);
        relayResult.setVisible(false);
        relayResult.addActionListener(e -> showRelayResult());
        resultActions.add(relayResult);
        resultActions.add(back);
        actions.add(resultActions, BorderLayout.EAST);
        panel.add(actions, BorderLayout.SOUTH);
        resultButton.setEnabled(false);
        resultButton.addActionListener(e -> showView(true));
        JPanel backdrop = new JPanel(new BorderLayout());
        backdrop.setBackground(ClientMain.BLUE);
        backdrop.add(panel);
        return backdrop;
    }

    private void refreshStandings() {
        standingRows.removeAll();
        if (resultTable.getRowCount() == 0) {
            List<String> players = lastResult == null ? playerNames() : lastResult.players();
            players.forEach(name -> addStandingRow(null, name, null));
        } else {
            for (int i = 0; i < resultTable.getRowCount(); i++) {
                Object place = resultTable.getValueAt(i, 0);
                addStandingRow(place instanceof Integer rank ? rank : null,
                        (String) resultTable.getValueAt(i, 1), (Integer) resultTable.getValueAt(i, 2));
            }
        }
        standingRows.revalidate();
        standingRows.repaint();
    }

    private void addStandingRow(Integer place, String name, Integer points) {
        boolean champion = Integer.valueOf(1).equals(place);
        Color accent = champion ? RESULT_GOLD : (place == null ? RESULT_MUTED : RESULT_LAVENDER);
        JPanel row = new Surface(new BorderLayout(12, 0), champion ? new Color(63, 94, 154) : RESULT_ROW,
                champion ? new Color(238, 184, 85) : RESULT_BORDER, 15);
        row.setBorder(new EmptyBorder(7, 10, 7, 12));
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 49));
        row.setPreferredSize(new Dimension(350, 49));
        JPanel rank = new Surface(new BorderLayout(), RESULT_NAVY, null, 10);
        rank.setPreferredSize(new Dimension(38, 32));
        JLabel badge = label(place == null ? "—" : String.valueOf(place), 18, accent, true);
        badge.setHorizontalAlignment(SwingConstants.CENTER);
        rank.add(badge);
        row.add(rank, BorderLayout.WEST);
        row.add(label(name, 16, RESULT_INK, true), BorderLayout.CENTER);
        JLabel total = points == null ? label("점수 대기", 12, RESULT_MUTED, false)
                : label(String.format("%,d점", points), 17, points < 0 ? RESULT_PINK : (champion ? RESULT_GOLD : RESULT_CYAN), true);
        row.add(total, BorderLayout.EAST);
        standingRows.add(row);
        standingRows.add(Box.createVerticalStrut(6));
    }

    private JPanel box() {
        JPanel panel = new JPanel(); panel.setBackground(PALE);
        panel.setBorder(new CompoundBorder(new LineBorder(NAVY, 3, true), new EmptyBorder(10,10,10,10)));
        return panel;
    }

    private static Font font(int size, boolean bold) {
        return new Font("Malgun Gothic", bold ? Font.BOLD : Font.PLAIN, size);
    }

    private static JLabel label(String text, int size, Color color, boolean bold) {
        JLabel label = new JLabel(text);
        label.setFont(font(size, bold));
        label.setForeground(color);
        return label;
    }

    private static JButton resultBackButton() {
        JButton button = new JButton("게임 화면") {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                Color fill = isEnabled() ? RESULT_CYAN : RESULT_BLUE;
                if (isEnabled() && getModel().isPressed()) fill = fill.darker();
                else if (isEnabled() && getModel().isRollover()) fill = fill.brighter();
                g.setColor(fill);
                g.fillRoundRect(0, 0, getWidth(), getHeight(), 12, 12);
                g.setColor(hasFocus() ? RESULT_LAVENDER : RESULT_BORDER);
                g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
                g.setFont(getFont());
                g.setColor(isEnabled() ? RESULT_NAVY : RESULT_MUTED);
                FontMetrics metrics = g.getFontMetrics();
                g.drawString(getText(), (getWidth() - metrics.stringWidth(getText())) / 2,
                        (getHeight() - metrics.getHeight()) / 2 + metrics.getAscent());
                g.dispose();
            }
        };
        button.setOpaque(false);
        button.setContentAreaFilled(false);
        button.setFont(font(12, true));
        button.setBorder(new EmptyBorder(6, 12, 6, 12));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setRolloverEnabled(true);
        return button;
    }

    private static final class Surface extends JPanel {
        private final Color fill;
        private final Color outline;
        private final int radius;

        Surface(LayoutManager layout, Color fill, Color outline, int radius) {
            super(layout);
            this.fill = fill;
            this.outline = outline;
            this.radius = radius;
            setOpaque(false);
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(fill);
            g.fillRoundRect(0, 0, getWidth(), getHeight(), radius, radius);
            if (outline != null) {
                g.setColor(outline);
                g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, radius, radius);
            }
            g.dispose();
        }
    }

    private static final class Trophy extends JComponent {
        Trophy() {
            setPreferredSize(new Dimension(68, 68));
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int size = Math.min(getWidth(), getHeight());
            g.translate((getWidth() - size) / 2.0, (getHeight() - size) / 2.0);
            g.scale(size / 64.0, size / 64.0);
            g.setColor(RESULT_GOLD);
            g.fillRoundRect(3, 3, 58, 58, 23, 23);
            g.setColor(RESULT_NAVY);
            g.setStroke(new BasicStroke(3.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawRoundRect(13, 17, 38, 18, 9, 9);
            g.fillRoundRect(20, 13, 24, 27, 11, 11);
            g.fillRect(30, 37, 4, 10);
            g.fillRoundRect(23, 46, 18, 5, 4, 4);
            g.dispose();
        }
    }

    private JPanel playerColumn(int start) {
        JPanel column = new JPanel(new GridLayout(2, 1, 0, 12)); column.setOpaque(false);
        column.setPreferredSize(new Dimension(116, 430));
        Color[] tones = {new Color(255,180,190), new Color(255,216,125),
                new Color(155,221,188), new Color(190,180,240)};
        for (int i = start; i < start + 2; i++) {
            JPanel card = box(); card.setLayout(new BorderLayout(0, 8));
            names[i] = new JLabel("빈 자리", SwingConstants.CENTER);
            names[i].setFont(new Font("SansSerif", Font.BOLD, 16));
            card.add(names[i], BorderLayout.NORTH);
            final Color tone = tones[i];
            JPanel avatar = new JPanel() {
                protected void paintComponent(Graphics graphics) {
                    super.paintComponent(graphics);
                    Graphics2D g = (Graphics2D) graphics.create();
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    int x = (getWidth()-78)/2, y = (getHeight()-78)/2;
                    g.setColor(tone); g.fillRoundRect(x,y,78,78,28,28);
                    g.setColor(NAVY); g.fillOval(x+20,y+26,7,10); g.fillOval(x+51,y+26,7,10);
                    g.setStroke(new BasicStroke(3)); g.drawArc(x+29,y+39,20,15,180,180); g.dispose();
                }
            };
            avatar.setOpaque(false); card.add(avatar);
            badges[i] = new JLabel("참가 대기", SwingConstants.CENTER);
            scoreLabels[i] = new JLabel(" ", SwingConstants.CENTER);
            scoreLabels[i].setFont(new Font("SansSerif", Font.BOLD, 16));
            scoreLabels[i].setForeground(NAVY);
            JPanel details = new JPanel(new GridLayout(2, 1, 0, 2));
            details.setOpaque(false);
            details.add(badges[i]);
            details.add(scoreLabels[i]);
            card.add(details, BorderLayout.SOUTH);
            column.add(card);
        }
        return column;
    }

    private void connect() {
        String address = host.getText().trim(), name = nickname.getText().trim();
        if (address.isEmpty() || !name.matches("[가-힣a-zA-Z0-9_]{1,12}")) {
            JOptionPane.showMessageDialog(this, "주소와 닉네임을 확인하세요. 닉네임: 한글·영문·숫자·밑줄 1~12자"); return;
        }
        connect.setEnabled(false); host.setEnabled(false); nickname.setEnabled(false);
        status.setText("접속 중...");
        sender.execute(() -> {
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress(address, SERVER_PORT), 3000);
                s.setSoTimeout(5000);
                DataInputStream reader = new DataInputStream(s.getInputStream());
                DataOutputStream writer = new DataOutputStream(s.getOutputStream());
                writer.writeUTF("/JOIN " + name); writer.flush();
                String response = reader.readUTF();
                if (!response.startsWith("/JOIN_OK ")) {
                    throw new IOException(switch (response) {
                        case "/ERROR DUPLICATE_NAME" -> "이미 사용 중인 닉네임이에요.";
                        case "/ERROR ROOM_FULL" -> "방이 가득 찼어요.";
                        case "/ERROR GAME_IN_PROGRESS" -> "게임이 끝난 뒤 들어올 수 있어요.";
                        default -> response;
                    });
                }
                s.setSoTimeout(0); socket = s; out = writer;
                SwingUtilities.invokeLater(() -> {
                    chat.setText("");
                    input.setText("");
                    status.setText("접속 완료 · " + name); input.setEnabled(true); send.setEnabled(true);
                    input.requestFocusInWindow();
                });
                Thread receiver = new Thread(() -> receive(s, reader), "server-receiver");
                receiver.setDaemon(true); receiver.start();
            } catch (IOException e) {
                close(s); SwingUtilities.invokeLater(() -> reset("접속 실패: " + e.getMessage()));
            }
        });
    }

    private void receive(Socket s, DataInputStream reader) {
        try {
            while (true) {
                String message = reader.readUTF();
                SwingUtilities.invokeLater(() -> handle(message));
            }
        } catch (IOException e) {
            // 연결이 닫히면 재접속할 수 있도록 화면을 복구한다.
        } finally {
            close(s); out = null; socket = null;
            SwingUtilities.invokeLater(() -> reset("연결이 종료되었습니다."));
        }
    }

    private void handle(String message) {
        try {
            if (handleRelay(message) || handleRound(message)) return;
        } catch (NumberFormatException e) {
            return;
        }
        if (message.startsWith("/MODE ")) {
            String[] parts = message.split(" ");
            if (parts.length != 3) return;
            try { mode = Mode.valueOf(parts[1]); }
            catch (IllegalArgumentException e) { return; }
            roomHost = parts[2];
            updateReadyButton();
            return;
        }
        if (handleDrawing(message)) return;
        if (message.equals("/LOBBY_RESET")) {
            readySubmitted = false;
            updateReadyButton();
            return;
        }
        if (message.startsWith("/PLAYERS ")) {
            String list = message.substring(9).trim();
            String[] users = list.isEmpty() ? new String[0] : list.split(" ");
            if (!active && users.length < playerCount) {
                readySubmitted = false;
            }
            playerCount = users.length;
            if (active && drawerName != null) {
                if (!List.of(users).contains(drawerName)) {
                    setGuessingAllowed(false, "출제자 퇴장");
                    game.setText("출제자가 나갔어요. 서버의 라운드 종료를 기다리는 중");
                } else if (playerCount < 2) {
                    setDrawingAllowed(false);
                    setGuessingAllowed(false, "참가 인원 부족");
                    game.setText("참가 인원이 부족해요. 서버의 라운드 종료를 기다리는 중");
                }
            }
            for (int i = 0; i < names.length; i++) {
                names[i].setText(i < users.length ? users[i] : "빈 자리");
            }
            updatePlayerBadges();
            updateScoreCards();
            refreshStandings();
            updateReadyButton();
        } else {
            String me = nickname.getText().trim();
            if (active && sound.isSelected() && message.matches("/NOTICE [가-힣a-zA-Z0-9_]{1,12} 님 정답! .*")) {
                SoundPlayer.play(SoundPlayer.CORRECT);
            }
            if (message.startsWith("/NOTICE " + me + " 님 정답!")) {
               setGuessingAllowed(false, "정답!"); // 맞혔으면 입력칸 끄기
            } else if (message.startsWith("/NOTICE " + me + " 님 오답!")) {
               guessHint.setText("오답!"); // 다시 시도할 수 있게 입력칸은 그대로
            }
           
           String text = message.startsWith("/CHAT_MSG ") ? message.substring(10)
                    : message.startsWith("/NOTICE ") ? "[안내] " + message.substring(8) : message;
            chat.append(text + "\n"); chat.setCaretPosition(chat.getDocument().getLength());
        }
    }

    private boolean handleRound(String message) {
        if (message.equals("/SCORE") || message.startsWith("/SCORE ")) {
            handleScores(message);
            return true;
        }
        if (message.equals("/RANK") || message.startsWith("/RANK ")) {
            handleRanking(message);
            return true;
        }
        String[] p = message.split(" ", 5);
        switch (p[0]) {
            case "/START" -> {
                if (p.length != 4) return true;
                int id = Integer.parseInt(p[1]);
                int seconds = Integer.parseInt(p[3]);
                if (id <= 0 || seconds <= 0 || (id <= round && !(matchFinished && id == 1))) return true;
                if (matchFinished) {
                    resetScores();
                }
                if (galleryDialog != null) galleryDialog.dispose();
                answerTimer.stop();
                board.hideResult();
                showView(false);
                round = id;
                active = true;
                drawerName = p[2];
                readySubmitted = false;
                updateReadyButton();
                board.clear();
                updateScoreCards();
                updatePlayerBadges();
                setDrawingAllowed(nickname.getText().trim().equals(drawerName));
                setGuessingAllowed(!board.drawingAllowed, board.drawingAllowed ? "출제 중" : " ");
                if (!board.drawingAllowed) guessInput.requestFocusInWindow();
                game.setText(round + "라운드 · 출제자 " + p[2]);
                showPrompt("제시어",
                        board.drawingAllowed ? "제시어를 기다리는 중" : "아래 정답 입력칸에 적어 보세요", false);
                roundDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
                updateCountdown();
                roundClock.restart();
                if (sound.isSelected()) SoundPlayer.play(SoundPlayer.START);
            }
            case "/MISSION", "/INK" -> {
                if (p.length != 3 || !active || relayId != 0 || Integer.parseInt(p[1]) != round) return true;
                board.canStartStroke = Integer.parseInt(p[2]) > 0;
                inkLabel.setText("제한 붓 · 남은 " + p[2] + "획");
            }
            case "/WORD" -> {
                if (message.startsWith("/WORD ") && active && board.drawingAllowed) {
                    showPrompt("제시어", message.substring(6), true);
                }
            }
            case "/RESULT" -> {
                String[] resultParts = message.split(" ", 4);
                if (resultParts.length != 4 || !active || !resultParts[1].equals(Integer.toString(round))) return true;
                String roundDrawer = drawerName;
                endRound();
                String winner = resultParts[2];
                String answer = resultParts[3];
                BufferedImage canvas = new BufferedImage(Board.WIDTH, Board.HEIGHT, BufferedImage.TYPE_INT_RGB);
                Graphics2D graphics = canvas.createGraphics();
                graphics.drawImage(board.image, 0, 0, null);
                graphics.dispose();
                drawings.add(new DrawingSnapshot(round, roundDrawer, answer, canvas));
                galleryButton.setEnabled(true);
                boolean correct = !winner.equals("-");
                String result = correct ? winner + " 정답!" : "시간 초과";
                Map<String, Integer> roundScores = scoreRound == round ? scores : Map.of();
                lastResult = new RoundResult(round, result, answer, playerNames(), roundScores);
                updateRoundResult();
                status.setText(round + "라운드 종료 · " + result);
                showPrompt("정답", answer, true);
                answerTimer.restart();
                board.showResult(correct ? "정답!" : "시간 초과", answer,
                        correct ? winner + " 님이 맞혔어요!" : "맞힌 참가자가 없어요");
                if (!correct && sound.isSelected()) SoundPlayer.play(SoundPlayer.TIMEOUT);
            }
            case "/ROUND_ABORT" -> {
                if (p.length != 2 || !active || !p[1].equals(Integer.toString(round))) return true;
                endRound();
                status.setText("참가자 퇴장으로 라운드가 중단되었습니다.");
                showPrompt("제시어", "다음 라운드를 기다리는 중", false);
            }
            case "/ERROR" -> {
                if (p.length != 2) return true;
                switch (p[1]) {
                    case "ALREADY_PLAYING" -> {
                        readySubmitted = false;
                        updateReadyButton();
                        status.setText("라운드가 끝난 뒤 준비할 수 있어요.");
                    }
                    case "INVALID_CHAT" -> status.setText("한 줄에 1~200자로 입력하세요.");
                    case "MODE_LOCKED" -> status.setText("대기실에서 방장만 모드를 바꿀 수 있어요.");
                    case "INK_EMPTY" -> {
                        board.canStartStroke = false;
                        board.showInkWarning();
                    }
                    case "RELAY_EMPTY" -> status.setText("그림을 그린 뒤 제출하세요");
                    case "RELAY_PRIVATE" -> guessHint.setText("이어말하기 중에는 채팅을 사용할 수 없어요");
                    case "ANSWER_LEAK" -> status.setText("정답은 채팅으로 보낼 수 없어요.");
                    case "UNKNOWN_COMMAND" -> {
                        if (!readySubmitted || active) return false;
                        readySubmitted = false;
                        updateReadyButton();
                        status.setText("준비 요청을 받는 팀원 서버인지 확인하세요.");
                    }
                    default -> { return false; }
                }
            }
            default -> { return false; }
        }
        return true;
    }

    // 점수는 서버가 확정한 전체 스냅샷으로만 갱신한다.
    private void handleScores(String message) {
        String[] parts = message.split(" ");
        if (matchFinished || parts.length < 4 || parts.length % 2 != 0) return;
        int receivedRound = Integer.parseInt(parts[1]);
        boolean current = receivedRound == round;
        boolean forLastResult = lastResult != null && lastResult.number() == receivedRound;
        if (!current && !(forLastResult && lastResult.points().isEmpty())) return;
        Map<String, Integer> received = new LinkedHashMap<>();
        for (int i = 2; i < parts.length; i += 2) {
            int points = Integer.parseInt(parts[i + 1]);
            if (!validScoreName(parts[i]) || received.putIfAbsent(parts[i], points) != null) return;
        }
        if (current) {
            scores.clear();
            scores.putAll(received);
            scoreRound = receivedRound;
            updateScoreCards();
        }
        if (forLastResult) {
            lastResult = new RoundResult(lastResult.number(), lastResult.outcome(), lastResult.answer(),
                    lastResult.players(), received);
            updateRoundResult();
        }
    }

    // 최종 /RESULT 이후 /RANK 라운드 순위 닉네임 점수 [순위 닉네임 점수 ...]
    private void handleRanking(String message) {
        String[] parts = message.split(" ");
        if (matchFinished || active || parts.length < 5 || (parts.length - 2) % 3 != 0
                || Integer.parseInt(parts[1]) != round) return;
        Map<String, Integer> finalScores = new LinkedHashMap<>();
        java.util.List<String> champions = new java.util.ArrayList<>();
        Object[][] rows = new Object[(parts.length - 2) / 3][3];
        for (int i = 2, row = 0; i < parts.length; i += 3, row++) {
            int position = Integer.parseInt(parts[i]);
            int points = Integer.parseInt(parts[i + 2]);
            String name = parts[i + 1];
            if (position < 1 || position > rows.length || !validScoreName(name)
                    || finalScores.putIfAbsent(name, points) != null) return;
            rows[row] = new Object[]{position, name, points};
            if (position == 1) champions.add(name);
        }
        scores.clear();
        scores.putAll(finalScores);
        scoreRound = round;
        matchFinished = true;
        resultHeading.setText("최종 순위");
        if (!champions.isEmpty()) {
            resultSummary.setText((champions.size() > 1 ? "공동 우승 · " : "우승 · ") + String.join(", ", champions));
        }
        resultAnswer.setText(lastResult != null && 
              lastResult.number() == round ? round + "라운드 종료 · 정답 " + lastResult.answer() : "게임 종료");
        resultScoreStatus.setText("서버 확정 결과");
        resultTable.setRowCount(0);
        for (Object[] row : rows) resultTable.addRow(row);
        updateScoreCards();
        showView(true);
        resultButton.setEnabled(true); // 게임이 끝나면 준비 버튼 켜기
        updateReadyButton(); // 게임 종료 후에도 다시 준비 가능
    }

    private boolean handleRelay(String message) {
        if (!message.startsWith("/RELAY_")) return false;
        String[] fields = message.split(" ", 4);
        switch (fields[0]) {
            case "/RELAY_STEP" -> {
                String[] step = message.split(" ");
                if (step.length != 7) return true;
                if (step[2].equals("1")) {
                    resetScores();
                    relayMatch = true;
                    updateScoreCards();
                    round = 0;
                    readySubmitted = false;
                } else clearRelayTurn();
                relayId = Integer.parseInt(step[1]);
                boolean firstTurn = step[2].equals("1");
                boolean myTurn = nickname.getText().trim().equals(step[4]);
                answerTimer.stop();
                board.hideResult();
                board.clear();
                if (galleryDialog != null) galleryDialog.dispose();
                showView(false);
                drawerName = step[4];
                updatePlayerBadges();
                game.setText("그림 이어말하기 " + step[2] + "/" + step[3] + " · " + step[4]);
                showPrompt("이어 그리기", myTurn ? (firstTurn ? "제시어를 기다리는 중" : "이전 그림을 받는 중")
                        : "다른 참가자의 차례예요", false);
                setDrawingAllowed(false);
                setGuessingAllowed(false, "그림 이어말하기");
                relaySubmit.setVisible(myTurn);
                relaySubmit.setEnabled(false);
                input.setEnabled(false);
                send.setEnabled(false);
                roundDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Integer.parseInt(step[6]));
                updateCountdown();
                roundClock.restart();
                updateReadyButton();
            }
            case "/RELAY_PROMPT" -> {
                String[] promptParts = message.split(" ", 3);
                if (promptParts.length == 3 && Integer.parseInt(promptParts[1]) == relayId && relaySubmit.isVisible()) {
                    showPrompt("그릴 내용", promptParts[2], true);
                    setDrawingAllowed(true);
                    relaySubmit.setEnabled(true);
                }
            }
            case "/RELAY_REVEAL" -> {
                clearRelayTurn();
                revealing = true;
                updateReadyButton();
                relayItems.clear();
                relayOutcome = switch (fields.length > 1 ? fields[1] : "") {
                    case "COMPLETE" -> "모든 참가자가 이어말하기를 마쳤어요.";
                    case "TIMEOUT" -> "시간이 끝나 지금까지 제출된 내용을 공개해요.";
                    default -> "이어말하기가 중단되어 제출된 내용만 공개해요.";
                };
            }
            case "/RELAY_TEXT" -> {
                if (revealing && fields.length == 4 && Integer.parseInt(fields[1]) == relayItems.size())
                    relayItems.add(new RelayItem(fields[2], fields[3], null));
            }
            case "/RELAY_ART" -> {
                if (revealing && fields.length == 3 && Integer.parseInt(fields[1]) == relayItems.size())
                    relayItems.add(new RelayItem(fields[2], null, null));
            }
            case "/RELAY_PICTURE" -> {
                if (fields.length == 2 && (revealing || relayId != 0)) {
                    pictureIndex = Integer.parseInt(fields[1]);
                    pictureData.setLength(0);
                }
            }
            case "/RELAY_DATA" -> {
                if (pictureIndex >= 0 && fields.length == 2 && pictureData.length() + fields[1].length() <= 1100000)
                    pictureData.append(fields[1]);
            }
            case "/RELAY_PICTURE_END" -> {
                if (pictureIndex < 0 || fields.length != 2 || Integer.parseInt(fields[1]) != pictureIndex) return true;
                try {
                    byte[] png = Base64.getDecoder().decode(pictureData.toString());
                    BufferedImage picture = ImageIO.read(new ByteArrayInputStream(png));
                    if (picture != null && picture.getWidth() == Board.WIDTH && picture.getHeight() == Board.HEIGHT) {
                        if (revealing && pictureIndex < relayItems.size()) {
                            RelayItem item = relayItems.get(pictureIndex);
                            relayItems.set(pictureIndex, new RelayItem(item.player(), null, picture));
                        } else if (!revealing && relayId != 0 && relaySubmit.isVisible()) {
                            relayReference = picture;
                            referenceButton.setIcon(new ImageIcon(picture.getScaledInstance(90, 53, Image.SCALE_SMOOTH)));
                            referenceButton.setText("");
                            referenceButton.getAccessibleContext().setAccessibleName("이전 그림 크게 보기");
                            referenceButton.setVisible(true);
                            showPrompt("이어 그리기", "이전 그림을 보고 빈 그림판에 그려 보세요", false);
                            setDrawingAllowed(true);
                            relaySubmit.setEnabled(true);
                        }
                    }
                } catch (IOException | IllegalArgumentException ignored) {
                    guessHint.setText("그림을 표시할 수 없어요.");
                } finally {
                    pictureIndex = -1;
                    pictureData.setLength(0);
                }
            }
            case "/RELAY_DONE" -> {
                revealing = false;
                relayResult.setVisible(!relayItems.isEmpty());
                matchFinished = true;
                resultHeading.setText("그림 이어말하기 결과");
                resultSummary.setText(relayOutcome);
                resultAnswer.setText("첫 제시어부터 마지막 그림까지 확인해 보세요");
                standings.setVisible(false);
                scoreRules.setVisible(false);
                for (int i = 1; i < relayItems.size(); i++) {
                    RelayItem item = relayItems.get(i);
                    if (item.picture() != null) {
                        drawings.add(new DrawingSnapshot(i, item.player(), relayItems.getFirst().text(), item.picture()));
                    }
                }
                galleryButton.setEnabled(!drawings.isEmpty());
                resultButton.setEnabled(true);
                status.setText("이어말하기 종료");
                showView(true);
                updateReadyButton();
            }
            default -> { return false; }
        }
        return true;
    }

    private void clearRelayTurn() {
        boolean wasRelaying = relayId != 0;
        relayId = 0;
        if (wasRelaying) endRound();
        relayReference = null;
        referenceButton.setVisible(false);
        referenceButton.setIcon(null);
        if (referenceDialog != null) referenceDialog.dispose();
        referenceDialog = null;
        revealing = false;
        pictureIndex = -1;
        pictureData.setLength(0);
        relaySubmit.setVisible(false);
        input.setEnabled(out != null);
        send.setEnabled(out != null);
    }

    private void showRelayReference() {
        if (relayReference == null) return;
        if (referenceDialog != null && referenceDialog.isShowing()) {
            referenceDialog.toFront();
            return;
        }
        referenceDialog = new JDialog(this, "이전 참가자의 그림", false);
        referenceDialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        referenceDialog.add(new JLabel(new ImageIcon(relayReference)));
        referenceDialog.pack();
        referenceDialog.setLocationRelativeTo(this);
        referenceDialog.setVisible(true);
    }

    private void showRelayResult() {
        JTabbedPane steps = new JTabbedPane();
        for (int i = 0; i < relayItems.size(); i++) {
            RelayItem item = relayItems.get(i);
            JPanel page = new JPanel(new BorderLayout(0, 10));
            page.setBorder(new EmptyBorder(12, 12, 12, 12));
            if (item.picture() != null) {
                page.add(new JLabel(new ImageIcon(item.picture())), BorderLayout.CENTER);
            } else {
                JTextArea text = new JTextArea(item.text() == null ? "그림을 표시할 수 없어요." : item.text(), 4, 34);
                text.setLineWrap(true);
                text.setWrapStyleWord(true);
                text.setEditable(false);
                text.setFont(font(19, true));
                page.add(new JScrollPane(text), BorderLayout.CENTER);
            }
            steps.addTab(i == 0 ? "시작 제시어" : i + " · " + item.player(), page);
        }
        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.add(new JLabel(relayOutcome), BorderLayout.NORTH);
        content.add(steps, BorderLayout.CENTER);
        JOptionPane.showMessageDialog(this, content, "그림 이어말하기 결과", JOptionPane.PLAIN_MESSAGE);
    }

    private record RelayItem(String player, String text, BufferedImage picture) {}

    private void showGallery() {
        if (drawings.isEmpty()) return;
        if (galleryDialog != null && galleryDialog.isShowing()) {
            galleryDialog.toFront();
            return;
        }
        galleryDialog = new JDialog(this, "이번 판 그림 모아보기", false);
        galleryDialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        JTabbedPane rounds = new JTabbedPane();
        for (DrawingSnapshot drawing : drawings) {
            JPanel page = new JPanel(new BorderLayout(0, 8));
            page.setBorder(new EmptyBorder(12, 12, 12, 12));
            JLabel caption = new JLabel(drawing.answer() + "  ·  출제 " + drawing.drawer(), SwingConstants.CENTER);
            caption.setFont(font(19, true));
            page.add(caption, BorderLayout.NORTH);
            page.add(new JLabel(new ImageIcon(drawing.image())), BorderLayout.CENTER);
            rounds.addTab(drawing.round() + (round == 0 ? "단계" : "라운드"), page);
        }
        galleryDialog.add(rounds);
        galleryDialog.pack();
        galleryDialog.setLocationRelativeTo(this);
        galleryDialog.setVisible(true);
    }

    private record DrawingSnapshot(int round, String drawer, String answer, BufferedImage image) {}

    private static boolean validScoreName(String name) {
        return name.matches("[가-힣a-zA-Z0-9_]{1,12}");
    }

    private void updateScoreCards() {
        for (int i = 0; i < scoreLabels.length; i++) {
            Integer points = scores.get(names[i].getText());
            scoreLabels[i].setText(relayMatch || i >= playerCount ? " " : (points == null ? "— 점" : points + "점"));
        }
    }

    private List<String> playerNames() {
        List<String> players = new ArrayList<>();
        for (int i = 0; i < playerCount && i < names.length; i++) players.add(names[i].getText());
        return players;
    }

    private void updatePlayerBadges() {
        for (int i = 0; i < badges.length; i++) {
            if (i >= playerCount) badges[i].setText("참가 대기");
            else if (relayId != 0) badges[i].setText(names[i].getText().equals(drawerName) ? "현재 차례" : "차례 대기");
            else if (!active) badges[i].setText("접속 중");
            else badges[i].setText(names[i].getText().equals(drawerName) ? "출제자" : "참가 중");
        }
    }

    private void updateRoundResult() {
        if (lastResult == null || matchFinished) return;
        resultButton.setEnabled(true);
        resultHeading.setText(lastResult.number() + "라운드 결과");
        resultSummary.setText(lastResult.outcome());
        resultAnswer.setText("정답  " + lastResult.answer());
        resultScoreStatus.setText(lastResult.points().isEmpty()
                ? "이번 라운드 점수 수신 대기 중" : "서버 확정 누적 점수");
        resultTable.setRowCount(0);
        var sorted = lastResult.points().entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).toList();
        int place = 0;
        for (int i = 0; i < sorted.size(); i++) {
            var entry = sorted.get(i);
            if (i == 0 || !entry.getValue().equals(sorted.get(i - 1).getValue())) place = i + 1;
            resultTable.addRow(new Object[]{place, entry.getKey(), entry.getValue()});
        }
        refreshStandings();
    }

    private void resetScores() {
        scores.clear();
        relayMatch = false;
        standings.setVisible(true);
        scoreRules.setVisible(true);
        clearRelayTurn();
        relayItems.clear();
        relayResult.setVisible(false);
        scoreRound = -1;
        lastResult = null;
        drawings.clear();
        galleryButton.setEnabled(false);
        if (galleryDialog != null) galleryDialog.dispose();
        matchFinished = false;
        resultButton.setEnabled(false);
        resultTable.setRowCount(0);
    }

    private record RoundResult(int number, String outcome, String answer, List<String> players,
                               Map<String, Integer> points) {
        RoundResult {
            players = List.copyOf(players);
            points = Collections.unmodifiableMap(new LinkedHashMap<>(points));
        }
    }

    private void showView(boolean results) {
        showingResults = results;
        viewLayout.show(views, results ? "results" : "board");
        SwingUtilities.invokeLater(this::updateReadyButton);
    }

    private void updateReadyButton() {
        boolean playing = relayId != 0 || revealing || active || (round > 0 && !matchFinished);
        lobbyMusic.update(bgm.isSelected() && out != null && !playing && !showingResults,
                bgmVolume.getValue());
        boolean canSelect = out != null && !playing && nickname.getText().trim().equals(roomHost);
        modeButtons.forEach((option, button) -> {
            button.setSelected(option == mode);
            button.setEnabled(canSelect);
        });
        readyButton.setText(readySubmitted ? "준비 완료" : "준비");
        readyButton.setEnabled(out != null && !playing && !readySubmitted && playerCount >= 2);
        if (out == null || playing) return;
        if (playerCount < 2) game.setText("다른 참가자를 기다리는 중");
        else game.setText(mode.label + " · " + (readySubmitted ? "다른 참가자의 준비를 기다리는 중"
                : (canSelect ? "모두 준비하면 자동 시작" : "방장이 모드를 선택해요")));
    }

    private void updateCountdown() {
        long nanos = roundDeadline - System.nanoTime();
        long seconds = Math.max(0L, (long) Math.ceil(nanos / 1_000_000_000.0));
        status.setText("남은 시간 " + seconds + "초");
    }

    private void endRound() {
        active = false;
        drawerName = null;
        board.canStartStroke = true;
        inkLabel.setText("");
        roundClock.stop();
        setDrawingAllowed(false);
        setGuessingAllowed(false, "라운드 종료");
        updatePlayerBadges();
        updateReadyButton();
    }

    private void showPrompt(String label, String value, boolean highlight) {
        promptLabel.setText(label);
        prompt.setText(value);
        prompt.setFont(new Font("SansSerif", Font.BOLD, highlight ? 30 : 16));
        prompt.setForeground(highlight ? NAVY : new Color(66, 81, 106));
    }

    private void setDrawingAllowed(boolean allowed) {
        board.drawingAllowed = allowed;
        board.previous = null;
        clear.setEnabled(allowed);
    }

    private void setGuessingAllowed(boolean allowed, String hint) {
        guessInput.setText("");
        guessInput.setEnabled(allowed);
        guessButton.setEnabled(allowed);
        guessHint.setText(hint);
    }

    private void submitGuess() {
        if ((!active && relayId == 0) || !guessButton.isEnabled() || out == null) return;
        String answer = guessInput.getText().trim();
        if (answer.isEmpty() || answer.length() > 200) {
            guessHint.setText("1~200자로 입력하세요");
            return;
        }
        guessInput.setText("");
        guessHint.setText("제출했어요");
        sendRaw("/GUESS " + round + " " + answer);
        guessInput.requestFocusInWindow();
    }

    private boolean handleDrawing(String message) {
        if (!message.startsWith("/DRAW") && !message.startsWith("/CLEAR")) return false;
        String[] parts = message.split(" ");
        boolean draw = parts[0].equals("/DRAW");
        if (!draw && !parts[0].equals("/CLEAR")) return false;
        if (parts.length != (draw ? 8 : 2)) return true;

        try {
            if ((!active && relayId == 0) || Integer.parseInt(parts[1]) != drawingId()) return true;
            if (!draw) {
                board.clear();
                return true;
            }
            Point a = new Point(Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
            Point b = new Point(Integer.parseInt(parts[4]), Integer.parseInt(parts[5]));
            int width = Integer.parseInt(parts[7]);
            if (a.equals(Board.clamp(a)) && b.equals(Board.clamp(b))
                    && parts[6].matches("[0-9A-Fa-f]{6}") && width >= 1 && width <= 20) {
                board.line(a, b, new Color(Integer.parseInt(parts[6], 16)), width);
            }
        } catch (NumberFormatException e) {
            // 잘못된 그림 메시지만 건너뛰고 다음 메시지를 처리한다.
        }
        return true;
    }

    private void reset(String reason) {
        answerTimer.stop();
        roundClock.stop();
        board.canStartStroke = true;
        inkLabel.setText("");
        board.hideResult();
        resetScores();
        showView(false);
        setGuessingAllowed(false, "라운드 대기 중");
        round = 0;
        roomHost = null;
        mode = Mode.CLASSIC;
        active = false;
        drawerName = null;
        setDrawingAllowed(false);
        readySubmitted = false;
        updateReadyButton();
        game.setText("서버에 접속하세요.");
        showPrompt("제시어", "라운드를 기다리는 중", false);
        board.clear();
        status.setText(reason); connect.setEnabled(true); host.setEnabled(true); nickname.setEnabled(true);
        input.setEnabled(false); send.setEnabled(false); handle("/PLAYERS ");
    }

    private void sendChat() {
        String text = input.getText().trim();
        if (text.isEmpty() || out == null) return;
        if (text.length()>200) { JOptionPane.showMessageDialog(this,"200자 이내로 입력하세요."); return; }
        input.setText("");
        sendRaw("/CHAT " + text);
    }

    private int drawingId() {
        return relayId == 0 ? round : relayId;
    }

    private void sendDraw(Point a, Point b, Color color, int width, boolean first) {
        if (out == null) return;
        String rgb = String.format("%06X", color.getRGB() & 0xFFFFFF);
        int id = drawingId();
        if (first) sendRaw("/PEN_DOWN " + id + " " + a.x + " " + a.y + " " + rgb + " " + width);
        else sendRaw("/DRAW " + id + " " + a.x + " " + a.y + " "
                + b.x + " " + b.y + " " + rgb + " " + width);
    }

    private void sendRaw(String message) {
        // 같은 접속의 전송 작업을 한 스레드에서 순서대로 처리한다.
        Socket s = socket;
        DataOutputStream writer = out;
        if (s == null || writer == null || s.isClosed()) return;
        sender.execute(() -> {
            if (s.isClosed()) return;
            try { writer.writeUTF(message); writer.flush(); }
            catch (IOException e) { close(s); }
        });
    }

    private static void close(Socket s) {
        if (s != null) try { s.close(); } catch (IOException ignored) {}
    }

    @FunctionalInterface
    private interface DrawListener {
        void draw(Point a, Point b, Color color, int width, boolean first);
    }

    private static class Board extends JPanel {
        private static final int WIDTH = 580;
        private static final int HEIGHT = 340;
        private static final int RESULT_HOLD_MS = 4100;
        private static final int RESULT_FADE_MS = 900;
        private String resultWord;
        private String resultTitle;
        private String resultWinner;
        private long resultStarted;
        private int resultHoldMs = RESULT_HOLD_MS;
        private final Timer resultTimer = new Timer(16, e -> {
            if (resultElapsed() >= resultHoldMs + RESULT_FADE_MS) hideResult();
            else repaint();
        });
        final BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        DrawListener onDraw;
        Runnable onPenUp;
        Runnable onInkExhausted;
        private Color strokeColor;
        private int strokeWidth;
        boolean drawingAllowed;
        boolean canStartStroke = true;
        Color color = Color.BLACK; int width = 4; Point previous;
        Board() {
            setPreferredSize(new Dimension(WIDTH, 290)); clear();
            setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
            MouseAdapter mouse = new MouseAdapter() {
                public void mousePressed(MouseEvent e) {
                    if (!drawingAllowed || previous != null || !SwingUtilities.isLeftMouseButton(e)) return;
                    Point point = imagePoint(e.getPoint());
                    if (!new Rectangle(WIDTH, HEIGHT).contains(point)) return;
                    if (!canStartStroke) {
                        if (onInkExhausted != null) onInkExhausted.run();
                        return;
                    }
                    previous = point;
                    strokeColor = color;
                    strokeWidth = width;
                    sendSegment(previous, previous, true);
                }
                public void mouseDragged(MouseEvent e) {
                    if (previous != null) {
                        Point next = clamp(imagePoint(e.getPoint()));
                        sendSegment(previous, next, false);
                        previous = next;
                    }
                }
                public void mouseReleased(MouseEvent e) {
                    if (previous != null && SwingUtilities.isLeftMouseButton(e)) {
                        previous = null;
                        if (onPenUp != null) onPenUp.run();
                    }
                }
            };
            addMouseListener(mouse); addMouseMotionListener(mouse);
        }

        private double imageScale() {
            return Math.min(getWidth() / (double) WIDTH, getHeight() / (double) HEIGHT);
        }

        private Point imagePoint(Point point) {
            double scale = imageScale();
            return new Point((int) Math.floor((point.x - (getWidth() - WIDTH * scale) / 2) / scale),
                    (int) Math.floor((point.y - (getHeight() - HEIGHT * scale) / 2) / scale));
        }
        private void sendSegment(Point a, Point b, boolean first) {
            if (onDraw != null) onDraw.draw(a, b, strokeColor, strokeWidth, first);
        }

        static Point clamp(Point p) {
            return new Point(Math.max(0, Math.min(WIDTH - 1, p.x)),
                    Math.max(0, Math.min(HEIGHT - 1, p.y)));
        }

        void line(Point a, Point b, Color color, int width) {
            Graphics2D g=image.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(color); g.setStroke(new BasicStroke(width,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
            g.drawLine(a.x,a.y,b.x,b.y); g.dispose(); repaint();
        }
        void clear() {
            Graphics2D g=image.createGraphics(); g.setColor(Color.WHITE);
            g.fillRect(0,0,580,340); g.dispose(); repaint();
        }
        void showInkWarning() {
            if (!"제한 붓".equals(resultTitle) || !resultTimer.isRunning())
                showCard("제한 붓", "모두 사용했어요", "이번 라운드의 획을 모두 썼어요", 1400);
        }

        void showResult(String title, String word, String winner) {
            showCard(title, word, winner, RESULT_HOLD_MS);
        }

        private void showCard(String title, String word, String winner, int holdMs) {
            resultHoldMs = holdMs;
            resultTitle = title;
            resultWord = word;
            resultWinner = winner;
            resultStarted = System.nanoTime();
            resultTimer.restart();
            repaint();
        }

        void hideResult() {
            resultTimer.stop();
            resultWord = null;
            repaint();
        }

        private long resultElapsed() {
            return (System.nanoTime() - resultStarted) / 1_000_000;
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            double scale = imageScale();
            if (scale <= 0) return;
            Graphics2D canvas = (Graphics2D) g.create();
            canvas.translate((getWidth() - WIDTH * scale) / 2, (getHeight() - HEIGHT * scale) / 2);
            canvas.scale(scale, scale);
            canvas.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            canvas.drawImage(image, 0, 0, null);
            canvas.dispose();
            if (resultWord == null) return;

            float alpha = 1f - Math.max(0, resultElapsed() - resultHoldMs) / (float) RESULT_FADE_MS;
            Graphics2D card = (Graphics2D) g.create();
            card.setComposite(AlphaComposite.SrcOver.derive(Math.max(0f, alpha)));
            card.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            card.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int width = Math.min(350, getWidth());
            int top = (getHeight() - 152) / 2;
            card.setColor(NAVY);
            card.fillRoundRect((getWidth() - width) / 2, top, width, 152, 28, 28);
            drawCentered(card, resultTitle, 28, top + 37, new Color(255, 234, 107));
            drawCentered(card, resultWord, 38, top + 87, Color.WHITE);
            drawCentered(card, resultWinner, 16, top + 123, Color.WHITE);
            card.dispose();
        }

        private void drawCentered(Graphics2D g, String text, int size, int baseline, Color color) {
            g.setFont(new Font("SansSerif", Font.BOLD, size));
            g.setColor(color);
            g.drawString(text, (getWidth() - g.getFontMetrics().stringWidth(text)) / 2, baseline);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new ClientMain().setVisible(true));
    }

    private static final class LobbyMusic {
        private final ExecutorService audioThread = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "lobby-music");
            thread.setDaemon(true);
            return thread;
        });
        private record Playback(boolean playing, int volume) {}

        private volatile Playback requested = new Playback(false, DEFAULT_BGM_VOLUME);
        private Clip clip;

        // 장치 접근을 직렬화하고, 긴 로딩 중에 바뀐 설정도 재생 직전에 다시 읽는다.
        void update(boolean playing, int volume) {
            Playback next = new Playback(playing, volume);
            if (next.equals(requested) || audioThread.isShutdown()) return;
            requested = next;
            audioThread.execute(this::sync);
        }

        private void sync() {
            Playback state = requested;
            if (!state.playing() || state.volume() == 0) {
                if (clip != null) clip.stop();
                return;
            }
            try {
                if (clip == null) open();
                state = requested;
                if (!state.playing() || state.volume() == 0) {
                    clip.stop();
                    return;
                }
                applyVolume(state.volume());
                if (!clip.isRunning()) clip.loop(Clip.LOOP_CONTINUOUSLY);
            } catch (IOException | LineUnavailableException | UnsupportedAudioFileException | IllegalArgumentException e) {
                System.err.println("BGM 재생 불가: " + e.getMessage());
            }
        }

        private void applyVolume(int volume) {
            if (clip.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                FloatControl gain = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
                float decibels = (float) (20 * Math.log10(volume / 100.0));
                gain.setValue(Math.clamp(decibels, gain.getMinimum(), gain.getMaximum()));
            } else if (clip.isControlSupported(FloatControl.Type.VOLUME)) {
                FloatControl control = (FloatControl) clip.getControl(FloatControl.Type.VOLUME);
                control.setValue(Math.clamp(volume / 100f, control.getMinimum(), control.getMaximum()));
            }
        }

        private void open() throws IOException, LineUnavailableException, UnsupportedAudioFileException {
            java.net.URL resource = ClientMain.class.getResource("audio/lobby.wav");
            if (resource == null) throw new IOException("audio/lobby.wav 파일을 찾을 수 없습니다.");
            try (AudioInputStream audio = AudioSystem.getAudioInputStream(resource)) {
                Clip player = AudioSystem.getClip();
                try {
                    player.open(audio);
                    clip = player;
                } finally {
                    if (clip == null) player.close();
                }
            }
        }

        void close() {
            requested = new Playback(false, requested.volume());
            if (audioThread.isShutdown()) return;
            audioThread.execute(() -> { if (clip != null) clip.close(); });
            audioThread.shutdown();
        }
    }

    private static final class SoundPlayer {
        static final int[] START = {523, 659};
        static final int[] CORRECT = {659, 784, 1047};
        static final int[] TIMEOUT = {392, 262};
        private static final int SAMPLE_RATE = 22050;

        private SoundPlayer() {}

        static void play(int[] notes) {
            Thread thread = new Thread(() -> {
                int samplesPerNote = SAMPLE_RATE * 13 / 100;
                byte[] pcm = new byte[notes.length * samplesPerNote];
                for (int n = 0; n < notes.length; n++) {
                    for (int i = 0; i < samplesPerNote; i++) {
                        double volume = Math.min(1.0, Math.min(i, samplesPerNote - 1 - i) / 150.0);
                        double wave = Math.sin(2 * Math.PI * notes[n] * i / SAMPLE_RATE);
                        pcm[n * samplesPerNote + i] = (byte) (48 * volume * wave);
                    }
                }
                try (Clip clip = AudioSystem.getClip()) {
                    clip.open(new AudioFormat(SAMPLE_RATE, 8, 1, true, false), pcm, 0, pcm.length);
                    clip.start();
                    Thread.sleep(130L * notes.length + 80);
                } catch (LineUnavailableException | IllegalArgumentException e) {
                    System.err.println("효과음 재생 불가: " + e.getMessage());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, "round-sound");
            thread.setDaemon(true);
            thread.start();
        }
    }
}
