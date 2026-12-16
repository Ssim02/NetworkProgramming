package catchmind.server;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

import java.nio.file.*;

public class ServerMain {
	// static final 상수들 정의 -> 이거 필요하면 쓰세요
	private static final int PORT = 5000;
	private static final int MAX_PLAYER = 4;
	private static final int MAX_CHAT_LENGTH = 200;

	// ---------- 그림판 관련 상수------------------------ //
	// 클라이언트 그림판(Board) 크기가 580 x 340 이므로
	// 좌표는 x: 0 ~ 579, y: 0 ~ 339 범위만 정상으로 본다.
	private static final int BOARD_WIDTH = 580;
	private static final int BOARD_HEIGHT = 340;
	// 굵기: 클라이언트 선택지는 2, 4, 8, 12 -> 서버는 1 ~ 20 범위로 여유 있게 허용
	private static final int MIN_STROKE = 1;
	private static final int MAX_STROKE = 20;
//	// 라운드: 12주차에 라운드가 생기기 전까지는 1로 고정
//	// (메시지 형식에 미리 라운드 칸을 넣어 두면, 12주차에 형식을 다시 바꿀 필요가 없음)
//	private static final int CURRENT_ROUND = 1;
	// -------------------------------------------------------- //

	// LinkedHashMap -> 들어온 순서대로 기억
	// client 명단은 하나만 쓰기 (final)
	private static final Map<String, Client> clients = new LinkedHashMap<>(); // 현재 들어와 있는 사람 목록 (닉네임 -> 연결) 형태

	// [12주차 추가] 서버 종료용
	private static ServerSocket server; // shutdown()에서 닫을 수 있도록 서버 보관
	private static volatile boolean running = true; // false가 되면, 종료 버튼으로 끈 것

	// [12주차 추가] 게임 상태 -> clients처럼 반드시 syncronized(ServerMain.class)안에서만 사용
	private static final List<String> WORDS = new ArrayList<>();
	private static final Map<String, Integer> LEVELS = new HashMap<>(); // [14주차 추가] 단어 -> 난이도 (1~3)
	private static final int ROUND_SECONDS = 60; // 한 라운드는 60초. 테스트 시나 밸런스 조절 시에 변경하면 됨
	private static final Set<String> ready = new HashSet<>(); // 준비한 사람 닉네임
	private static int currentRound = 0; // 현재 라운드 번호
	private static String drawer = null; // 출제자 (null이면 대기 중)
	private static String word = null; // 제시어

	// [13주차 추가] 점수 / 출제 순서 / 게임 진행
	private static final int SCORE_CORRECT = 100; // 처음으로 정답 맞춘 정답자 점수 (다음부터 순서대로 2등은 70, 3등은 40..)
	private static final int SCORE_WRONG = -10; // 오답 입력 시 감점
	private static final int SCORE_DRAWER = 5; // 출제자 점수 (누군가 맞혔을 때만)
	private static final int RESULT_SECONDS = 3; // 결과 화면을 보여주는 시간
	private static final Map<String, Integer> scores = new LinkedHashMap<>(); // 닉네임 -> 점수
	private static final List<String> drawerOrder = new ArrayList<>(); // 출제 순서
	private static int orderIndex = 0; // 다음 출제자가 drawerOrder의 몇 번째인지
	private static boolean gameRunning = false; // 게임 전체 진행 여부
	private static Thread roundTimer = null; // 현재 라운드의 시간 종료 타이머
	private static final List<String> solved = new ArrayList<>(); // 현재 라운드 정답자 (맞힌 순서로)

	// [14주차 추가] 게임 모드: CLASSIC(기본), INK(제한 붓)
	private static String mode = "CLASSIC";
	private static final int[] INK_MIN = { 5, 8, 12 }; // 제한 붓 : 한 라운드에 그을 수 있는 획 수. 각각 난이도 1, 2, 3의 최소 획수

	private static int ink = 0; // 이번 라운드에 남은 횟수

	// [이어말하기 모드 관련 상수]
	private static final int RELAY_SECONDS = 45; // 한 사람이 그리는 시간
	private static final BufferedImage canvas = new BufferedImage(BOARD_WIDTH, BOARD_HEIGHT,
			BufferedImage.TYPE_INT_RGB); // 서버의 그림판
	private static boolean drawn = false; // 이번 차례에 그린 것이 있는지
	private static final List<String> pictures = new ArrayList<>(); // 제출된 그림 (PNG -> Base64 문자열), 차례 순서대로
	private static final List<String> painters = new ArrayList<>(); // 그림을 제출한 사람, pictures와 같은 순서
	private static final int CHUNK = 12000; // 그림을 나누어 보낼 때 한 조각의 글자 수
	private static int relayId = 1000; // 이어말하기 차례 번호. 라운드 번호(1, 2, 3...)와 겹치지 않도록 1001부터 사용

	// [14주차 추가] 획 이어짐 검사 : 지금 그리고 있는 획의 마지막 점
	// 그리는 사람(출제자)은 한 번에 한 명뿐이므로 static 하나로 충분
	// - /PEN_DOWN으로 획을 시작해야 /DRAW를 받음 -> /PEN_DOWN 없이 /DRAW만 보내서 제한 붓 획수를 건너뛰는 것을 막음
	// - /DRAW의 시작점은 바로 앞 선의 끝점과 같아야 하고, 색과 굵기는 획을 시작할 때와 같아야 함
	private static boolean penDown = false; // 획을 그리는 중인지 (/PEN_DOWN ~ /PEN_UP 사이)
	private static int lastX, lastY; // 마지막 점
	private static String lastColor; // 이번 획의 색
	private static int lastStroke; // 이번 획의 굵기

	// [14주차 추가] 이번 라운드를 시작할 때 접속해 있던 사람 (전원 정답 판정에 사용)
	// 라운드 도중에 들어온 사람은 이번 라운드 정답을 낼 수 없으므로, 전원 정답 판정에서 빼야 함
	private static final Set<String> roundPlayers = new HashSet<>();

	// [14주차 추가] 게임 중 입장 처리 (팀원과 협의 중 -> 지금은 false)
	// false : 게임 중에는 /ERROR GAME_IN_PROGRESS로 입장 거부 (팀 최종 클라이언트·README 기준)
	// true : 입장은 받고, 다음 라운드부터 정답 맞히기에 참여 (출제는 다음 게임부터)
	// -> 제안서의 "관전"처럼 지금 그림을 보여주려면 클라이언트에 관전 상태가 추가로 필요함
	private static final boolean JOIN_DURING_GAME = false;

	// [14주차 추가] 전송 큐 : 한 사람에게 쌓일 수 있는 최대 메시지 수
	// 이만큼 쌓였다면 그 사람은 메시지를 읽지 못하는 상태 -> 연결을 끊음
	private static final int QUEUE_LIMIT = 1024;

	public static void main(String[] args) throws IOException {
		try (ServerSocket ss = new ServerSocket(PORT)) {
			// [13주차 추가] 제시어 읽기 : 한글 2~10자 단어들
			for (String line : Files.readAllLines(Path.of("words.txt"))) {
				// [14주차 변경] split(" ") -> split("\\s+") : 단어와 난이도 사이에 공백이나 탭이 여러 개 있어도 읽음
				String[] p = line.trim().split("\\s+"); // [단어] 또는 [단어, 난이도]
				String w = p[0];
				// [14주차 추가] 칸이 3개 이상이거나, 난이도가 1~3이 아니면 그 줄은 건너뜀
				// (난이도 4가 들어오면 INK_MIN[3]에서 서버가 멈추므로 읽을 때 미리 거름)
				if (p.length > 2 || (p.length == 2 && !p[1].matches("[1-3]"))) {
					System.out.println("words.txt 형식 오류로 건너뜀: " + line);
					continue;
				}
				if (w.matches("[가-힣]{2,10}") && !WORDS.contains(w)) {
					WORDS.add(w);
					if (p.length == 2) {
						LEVELS.put(w, Integer.parseInt(p[1]));
					}
				}
			}
			System.out.println("제시어 " + WORDS.size() + "개 (난이도 지정 " + LEVELS.size() + "개)");
			// [14주차 추가] 한 게임에서 최대 MAX_PLAYER개의 단어를 겹치지 않게 쓰므로, 그보다 적으면 시작하지 않음
			if (WORDS.size() < MAX_PLAYER) {
				System.out.println("words.txt에 제시어가 " + MAX_PLAYER + "개 이상 필요합니다.");
				return;
			}

			server = ss; // 필드에 보관 -> shutdown()이 닫을 수 있게
			// [14주차 변경] 화면이 없는 환경(자동 점검 등)에서는 제어 창을 띄우지 않음
			if (!GraphicsEnvironment.isHeadless()) {
				SwingUtilities.invokeLater(() -> createControlWindow()); // 제어 창 -> EDT에서 생성
			}
			System.out.println("CatchCatch server: TCP " + PORT);

			while (running) {
				Socket socket = ss.accept(); // 접속 올 때까지 대기 (shutdown()이 닫으면 여기서 SocketException)
				new Thread(new Client(socket), "client-" + socket.getRemoteSocketAddress()).start(); // client-/ip:port
																										// 형식으로 나오게
			}
		} catch (BindException e) {
			// 포트를 이미 다른 프로그램이 쓰고 있는 경우
			System.out.println("PORT " + PORT + "가 이미 사용 중입니다. 실행 중인 서버를 먼저 종료하세요. ");
			if (!GraphicsEnvironment.isHeadless()) // [14주차 추가] 화면이 없으면 안내 창 생략
				JOptionPane.showMessageDialog(null, "PORT " + PORT + "에서 이미 서버가 실행 중입니다.\n기존 서버를 종료한 뒤 다시 실행하세요. ",
					"서버 실행 실패", JOptionPane.ERROR_MESSAGE);
			System.exit(1); // 1 -> 비정상 종료
		} catch (SocketException e) {
			// shutdown()이 ServerSocket을 닫으면 accept()가 이 예외를 던짐
			if (running) {
				throw e; // 종료 버튼 때문이 아니면 진짜 오류 -> 그대로 밖으로
			}
			System.out.println("서버를 종료했습니다.");
		}
	}

	// 명단에 있는 모든 사람들에게 같은 메시지 전송 and server console에도 찍히게
	// synchronized -> mutex 같은거
	// 동기화 -> clients 명단 모든 스레드가 같이 쓰니까, 명단 접근하는 곳은 전부 동기화해서 한 번에 한 스레드만 들어가도록
	// 묶인 곳이 TestServer.class니까, 전부 이걸로 묶어야 의미있음 (broadcast, players, 입장, 퇴장 모두
	// 묶어야함)
	// 접속자가 들어올 때(입장)는 중복, 정원 검사 + 등록을 한번에 해야함 (이거 안하면 두 명이 동시에 검사 통과 -> 같은 이름 2명
	// 생기거나 정원 초과 가능성 존재)
	private static synchronized void broadcast(String message) {
		// 들어올 때 자동으로 lock
		for (Client c : clients.values())
			c.send(message);
		System.out.println(message);
		// unlock
	}

	/// [14주차 변경] 그림 메시지를 전원에게 전송 (그린 사람 포함)
	// - 클라이언트가 서버에서 돌려받은 선만 화면에 그리므로, 보낸 사람에게도 보내야 함
	// - broadcast()와 달리 콘솔에 출력하지 않음 (/DRAW가 너무 많이 와서)
	private static synchronized void broadcastDraw(String message) {
		for (Client client : clients.values()) {
			client.send(message);
		}
	}

	// keyset()으로 명단에서 닉네임만 꺼내고, 이걸 broadcast함
	// ex) /PLAYERS user1 user2
	// 접속자에 변동이 생길 때마다 호출해서 명단 재전송
	private static synchronized void players() {
		broadcast("/PLAYERS " + String.join(" ", clients.keySet()));
		broadcast("/MODE " + mode + " " + host()); // 방장이 바뀔 수 있으므로, 같이 전송
	}

	// [14주차 추가] 방장 = 가장 먼저 들어온 사람 (아무도 없으면 "-")
	private static String host() {
		return clients.isEmpty() ? "-" : clients.keySet().iterator().next();
	}

	// [14주차 추가] 대기실 초기화 : 준비 상태를 비우고, 모든 화면의 모드·방장·준비 버튼을 맞춤
	// 대기실 인원이 바뀌거나(입장·퇴장), 모드가 바뀌거나, 게임이 끝나 대기실로 돌아갈 때 호출
	// -> 누군가 모르는 사이에 바뀐 조건으로 게임이 시작되지 않도록, 모두 다시 준비해야 함
	// 반드시 synchronized 안에서
	private static void lobbyReset() {
		ready.clear();
		broadcast("/MODE " + mode + " " + host());
		broadcast("/LOBBY_RESET"); // 클라이언트의 준비 버튼 초기화
	}

	// [13주차 추가] 게임 시작 : 점수 초기화 + 출제 순서 만들기 -> 첫 라운드 시작
	// 반드시 synchronized 안에서 호출 (handleReady에서 부름)
	private static void startGame() {
		scores.clear();
		drawerOrder.clear();
		for (String n : clients.keySet()) { // 현재 접속자 = 이번 게임 참가자
			scores.put(n, 0); // 점수는 0점으로 시작
			drawerOrder.add(n);
		}
		Collections.shuffle(drawerOrder); // 출제 순서는 무작위로
		Collections.shuffle(WORDS); // 제시어도 무작위로
		orderIndex = 0;
		currentRound = 0; // 매 게임마다 1라운드부터 다시 시작
		gameRunning = true;
		ready.clear(); // 준비 상태 : 게임 시작 시 한 번만 비움

		if (mode.equals("RELAY")) {
			pictures.clear(); // 지난 게임의 그림 비우기
			painters.clear();
			word = WORDS.get(0); // 첫 사람에게만 보여줄 제시어
			startRelayTurn();
		} else {
			broadcast("/NOTICE 게임을 시작합니다. 총 " + drawerOrder.size() + "라운드");
			startRound();
		}
	}

	// [14주차 추가] 이어말하기 : 서버 그림판을 흰색으로 지우기
	private static synchronized void clearCanvas() {
		Graphics2D g = canvas.createGraphics();
		g.setColor(Color.WHITE);
		g.fillRect(0, 0, BOARD_WIDTH, BOARD_HEIGHT);
		g.dispose();
		drawn = false;
	}

	// [14주차 추가] 이어말하기 : 서버 그림판에 선 그리기
	private static synchronized void drawCanvas(int x1, int y1, int x2, int y2, String color, int stroke) {
		Graphics2D g = canvas.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(new Color(Integer.parseInt(color, 16)));
		g.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.drawLine(x1, y1, x2, y2);
		g.dispose();
		if (!color.equalsIgnoreCase("FFFFFF")) { // 지우개는 그린 것으로 치지 않음
			drawn = true;
		}
	}

	// [14주차 추가] 이어말하기 : 그림 하나를 여러 조각으로 나누어 전송
	private static void sendPicture(Client client, int index, String picture) {
		client.send("/RELAY_PICTURE " + index); // 시작
		for (int i = 0; i < picture.length(); i += CHUNK) {
			client.send("/RELAY_DATA " + picture.substring(i, Math.min(i + CHUNK, picture.length())));
		}
		client.send("/RELAY_PICTURE_END " + index); // 끝
	}

	// [14주차 추가] 이어말하기 : 다음 사람 차례 시작
	// currentRound = 몇 번째 사람인지(1, 2, 3...), relayId = 그리기 메시지에 붙는 차례 번호
	private static void startRelayTurn() {
		drawer = nextDrawer();
		if (drawer == null) { // 모두 그림 -> 결과 공개
			revealRelay("COMPLETE");
			return;
		}
		currentRound++;
		relayId++;
		clearCanvas(); // 차례마다 빈 그림판에서 시작
		penDown = false; // 앞 사람이 그리던 획은 끝난 것으로
		// /RELAY_STEP 차례번호 단계 전체단계 이름 DRAW 제한시간
		broadcast("/RELAY_STEP " + relayId + " " + currentRound + " " + drawerOrder.size() + " " + drawer
				+ " DRAW " + RELAY_SECONDS);
		Client client = clients.get(drawer);
		if (currentRound == 1) {
			client.send("/RELAY_PROMPT " + relayId + " " + word); // 첫 사람은 제시어를 받음
		} else {
			sendPicture(client, 0, pictures.get(pictures.size() - 1)); // 다음 사람부터는 바로 앞 그림만 받음
		}

		// 한 사람당 RELAY_SECONDS초. 시간이 끝나면 지금까지 제출된 그림만 공개
		stopTimer(); // 앞 사람의 타이머 정리
		int thisId = relayId; // 이 타이머가 담당하는 차례 번호를 기억
		Thread timer = new Thread(() -> {
			try {
				Thread.sleep(RELAY_SECONDS * 1000L);
			} catch (InterruptedException e) {
				return;
			}
			synchronized (ServerMain.class) {
				// 아직 이어말하기 중 && 내가 담당한 차례 그대로 -> 이 경우에만 종료
				if (gameRunning && relayId == thisId) {
					revealRelay("TIMEOUT");
				}
			}
		}, "timer-relay-" + thisId);
		timer.setDaemon(true);
		timer.start();
		roundTimer = timer;
	}

	// [14주차 추가] 이어말하기 : 결과 공개 후 대기실로
	// reason : COMPLETE(모두 그림), TIMEOUT(시간 초과), CANCELLED(누가 나감)
	// 공개 순서 : 0번 = 처음 제시어, 1번부터 = 제출된 그림 (그린 순서대로)
	// 반드시 synchronized 안에서
	private static void revealRelay(String reason) {
		stopTimer();
		broadcast("/RELAY_REVEAL " + reason);
		broadcast("/RELAY_TEXT 0 - " + word); // /RELAY_TEXT 순서 작성자 문장 (제시어는 작성자가 없으므로 -)
		for (int i = 0; i < pictures.size(); i++) {
			int index = i + 1; // 0번은 제시어이므로 그림은 1번부터
			broadcast("/RELAY_ART " + index + " " + painters.get(i)); // /RELAY_ART 순서 작성자
			for (Client client : clients.values()) {
				sendPicture(client, index, pictures.get(i)); // 그림은 조각으로 나누어 한 명씩 전송
			}
		}
		broadcast("/RELAY_DONE");

		// 게임 상태 초기화 -> 대기실로
		gameRunning = false; // 이 이후로 다시 /READY가 가능해짐
		drawer = null;
		word = null;
		penDown = false;
		pictures.clear();
		painters.clear();
		clearCanvas();
		lobbyReset(); // 준비 초기화 + /MODE + /LOBBY_RESET
	}

	// [14주차 추가] 자고 있는 타이머 정리 (InterruptedException으로 깨어나서 바로 return)
	private static void stopTimer() {
		if (roundTimer != null) {
			roundTimer.interrupt();
			roundTimer = null;
		}
	}

	// [14주차 추가] 이어말하기 : 그림판에 흰색이 아닌 점이 하나라도 있는지
	// drawn만 보면, 그린 뒤 지우개로 전부 덮은 그림도 제출됨 -> 실제 그림판을 확인
	private static boolean hasDrawing() {
		for (int y = 0; y < BOARD_HEIGHT; y++) {
			for (int x = 0; x < BOARD_WIDTH; x++) {
				if (canvas.getRGB(x, y) != Color.WHITE.getRGB()) {
					return true;
				}
			}
		}
		return false;
	}

	// [14주차 추가] 이어말하기 게임이 진행 중인지
	private static synchronized boolean relaying() {
		return gameRunning && mode.equals("RELAY");
	}

	// [13주차 추가] 출제 순서에서 다음 출제자 선택
	// 퇴장한 사람 차례는 건너뛰고, 더이상 남은 차례가 없으면 null(즉 모두 한번씩 출제한 것)
	private static String nextDrawer() {
		while (orderIndex < drawerOrder.size()) {
			String n = drawerOrder.get(orderIndex++);
			if (clients.containsKey(n)) {
				return n; // 아직 접속 중인 유저
			}
		}
		return null;
	}

	// [12주차 추가] 라운드 시작
	private static void startRound() {
		drawer = nextDrawer(); // 출제자는 순서대로(어짜피 shuffle()로 섞으므로, 출제자 순서는 시작 시점에 랜덤으로 결정됨)
		if (drawer == null) { // 모두 한 번씩 출제한 경우 -> 게임 종료
			endGame();
			return;
		}
		word = WORDS.get(currentRound); // [13주차 변경] 단어를 섞인 목록에서 순서대로 가져옴 -> 한 게임 안에선 중복 단어 등장 x
		currentRound++;
		// ready.clear(); // 다음 라운드 준비를 위해 준비 상태 초기화 -> [13주차 변경] startGame()에서 한 번만
		// 비우고, 라운드마다 ready 안받으므로 필요 없음

		solved.clear(); // 정답자 목록은 라운드마다 비움
		roundPlayers.clear(); // [14주차 추가] 이번 라운드 참가자 = 지금 접속해 있는 사람
		roundPlayers.addAll(clients.keySet());
		penDown = false; // [14주차 추가] 앞 라운드에서 그리던 획은 끝난 것으로

		broadcast("/START " + currentRound + " " + drawer + " " + ROUND_SECONDS);
		if (mode.equals("INK")) { // [14주차 추가] 제한 붓 : 라운드마다 획수를 다시 채움
			int level = LEVELS.getOrDefault(word, 2); // 난이도가 없으면 보통으로 지정(2)
			ink = INK_MIN[level - 1] + new Random().nextInt(4); // 최소 획수 + 0~3
			broadcast("/MISSION " + currentRound + " " + ink);
		}
		clients.get(drawer).send("/WORD " + word); // 제시어는 출제자에게만
		System.out.println("(제시어: " + word + ")"); // 서버 콘솔 확인용

		// 시간 종료 타이머
		// 라운드를 시작할 때 타이머 스레드를 하나 띄움. 60초동안 슬립하고, 슬립 끝난 시점에도 아직 아무도 정답 맞추지 못했다면 라운드를 끝낸다
		int thisRound = currentRound; // 이 타이머가 담당하는 라운드 번호를 기억
		Thread timer = new Thread(() -> {
			try {
				Thread.sleep(ROUND_SECONDS * 500L); // 라운드 시간 절반 대기 (이 시간 지나면 초성 힌트 제공)
				synchronized (ServerMain.class) {
					if (drawer != null && currentRound == thisRound) {
						broadcast("/NOTICE 힌트: " + chosung(word));
					}
				}
				Thread.sleep(ROUND_SECONDS * 500L); // 힌트 제공 후 나머지 시간 대기
			} catch (InterruptedException e) {
				return;
			}
			synchronized (ServerMain.class) {
				// 아직 라운드 진행 중 && 내가 담당한 라운드 -> 이 경우에만 종료
				if (drawer != null && currentRound == thisRound) {
					endRound();
				}
			}
		}, "timer-round-" + thisRound);
		timer.setDaemon(true);
		timer.start();
		roundTimer = timer; // [13주차 추가] endRound()에서 깨울 수 있도록 보관

	}

	// [13주차 추가] 초성 힌트 -> 초성 추출해서 힌트 보여주기
	private static String chosung(String text) {
		String cho = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
		StringBuilder sb = new StringBuilder();
		for (char c : text.toCharArray()) {
			sb.append(cho.charAt((c - '가') / 588));
		}
		return sb.toString();
	}

	// [13주차 추가] 점수판 전송
	// /SCORE 라운드 이름 점수 ... ex) /SCORE 1 user1 10 user2 7
	private static void sendScore() {
		StringBuilder sb = new StringBuilder("/SCORE " + currentRound);
		for (Map.Entry<String, Integer> e : scores.entrySet()) {
			sb.append(" ").append(e.getKey()).append(" ").append(e.getValue());
		}
		broadcast(sb.toString());
	}

	// [13주차 변경] 라운드 종료
	// winner : 맞힌 사람 닉네임 (시간 초과 시 '-')
	private static void endRound() {
		// 1. 결과에 표시할 사람 = 1등 (아무도 못 맞혔으면 '-')
		String winner = solved.isEmpty() ? "-" : solved.get(0);
		if (!solved.isEmpty()) {
			scores.merge(drawer, SCORE_DRAWER, Integer::sum); // 출제자 + 5. 정답자 점수는 handleGuess에서 처리
		}

		// 2. 결과 + 점수 전송 (RESULT 다음에 바로 SCORE)
		broadcast("/RESULT " + currentRound + " " + winner + " " + word);
		sendScore();
		closeRound();
	}

	// [14주차 주차] 라운드 정리 + 3초 뒤 다음 라운드 (정상 종료, 중단 두 경우 모두 사용)
	private static void closeRound() {
		// 3. 라운드 상태 초기화
		drawer = null;
		word = null;
		// 라운드 끝 -> 해당 라운드의 타이머를 정리
		// 자고 있던 타이머 -> InterruptedException으로 깨어나서 바로 return;
		// 이 기능으로, 다음 게임의 같은 번호 라운드를 잘못 끝내버리는 문제 방지 가능
		if (roundTimer != null) { // 이 라운드의 시간 종료 타이머 정리
			roundTimer.interrupt();
			roundTimer = null;
		}

		// 4. 결과 화면 RESULT_SECONDS초 뒤 다음 라운드 (마지막이면 startRound가 게임 종료 처리)
		int finishedRound = currentRound;
		Thread next = new Thread(() -> {
			try {
				Thread.sleep(RESULT_SECONDS * 1000L); // lock 밖에서 대기
			} catch (InterruptedException e) {
				return;
			}
			synchronized (ServerMain.class) {
				// 게임 진행 중 + 대기 상태 + 내가 기다린 라운드 그대로 -> 다음 라운드
				if (gameRunning && drawer == null && currentRound == finishedRound) {
					startRound();
				}
			}
		}, "next-round-" + finishedRound);
		next.setDaemon(true);
		next.start();
	}

	// [14주차 추가] 출제자를 뺀 전원이 맞혔는지
	// [14주차 변경] 라운드 도중에 들어온 사람은 이번 라운드 정답을 낼 수 없으므로 빼고 셈 (roundPlayers에 없는 사람)
	// -> 빼지 않으면 나머지가 전원 맞혀도 라운드가 끝나지 않음
	private static boolean allSolved() {
		for (String n : clients.keySet()) {
			if (roundPlayers.contains(n) && !n.equals(drawer) && !solved.contains(n)) {
				return false; // 아직 못 맞힌 사람이 존재
			}
		}
		return true;
	}

	// [14주차 추가] 누가 나간 뒤 게임을 어떻게 할지 결정 (명단에서 지운 다음에 호출)
	// 반드시 synchronized 안에서
	private static void handleLeave() {
		if (!gameRunning || !running) { // 게임 중이 아니거나 서버 종료 중
			return;
		}
		// [14주차 추가] 이어말하기 : 누가 나가면 순서가 끊기므로, 지금까지 제출된 그림만 공개하고 끝냄
		if (mode.equals("RELAY")) {
			revealRelay("CANCELLED");
			return;
		}
		boolean tooFew = clients.size() < 2;
		if (tooFew) { // [14주차 추가] 게임이 끝나는 이유를 먼저 안내
			broadcast("/NOTICE 인원이 부족해 게임을 종료합니다.");
		}
		// 1. 출제자가 나갔거나 2명 미만 -> 라운드 중단 (결과 발표 x)
		if (drawer != null && (!clients.containsKey(drawer) || tooFew)) {
			broadcast("/ROUND_ABORT " + currentRound);
			closeRound();
		}
		// 2. 2명 미만 -> 게임 종료, 아니면 남은 사람이 전원 정답인지 확인
		if (tooFew) {
			endGame();
		} else if (drawer != null && allSolved()) {
			endRound();
		}
	}

	// [13주차 추가] 게임 종료 : 최종 순위 전송 후 대기 상태로
	// /RANK 라운드 순위 이름 점수 ... ex) /RANK 3 1 user1 20 2 user2 15 2 user3 15
	// 반드시 synchronized 안에서
	private static void endGame() {
		// 1. 점수 높은 순으로 정렬
		List<Map.Entry<String, Integer>> list = new ArrayList<>(scores.entrySet());
		list.sort((a, b) -> b.getValue() - a.getValue()); // 점수 정렬. 결과가 음수면 a가 앞, 양수면 b가 앞이 됨.

		// 2. 순위 결정 (점수가 앞 사람과 같으면, 순위 유지)
		StringBuilder sb = new StringBuilder("/RANK " + currentRound);
		int rank = 0;
		for (int i = 0; i < list.size(); i++) {
			Map.Entry<String, Integer> e = list.get(i);
			if (i == 0 || !e.getValue().equals(list.get(i - 1).getValue())) {
				rank = i + 1;
			}
			sb.append(" ").append(rank).append(" ").append(e.getKey()).append(" ").append(e.getValue());
		}
		// 3. 대기 상태로 변경 후 전송
		gameRunning = false; // 이 이후로 다시 /READY가 가능해짐
		broadcast(sb.toString());
		// 4. [14주차 추가] 대기실로 돌아감 : 준비 초기화 + /MODE + /LOBBY_RESET
		// /RANK보다 먼저 보내면 클라이언트가 결과 화면을 띄우기 전에 대기실 상태가 바뀌므로, /RANK 다음에 보냄
		lobbyReset();
	}

	// [12주차 추가] 서버 종료 : 종료 버튼에서 호출
	// 1. running == false -> 일부러 끈 것이라고 표시"
	// 2. ServerSocket 닫기 -> main의 accept()가 깨어나서 종료
	// 3. 모든 클라이언트 소켓 닫기 -> 각 스레드의 readUTF()가 깨어나서 기존 퇴장 처리 실행
	static void shutdown() {
		List<Client> copy;
		synchronized (ServerMain.class) {
			if (!running) {
				return; // 이미 종료 -> 무시
			}
			running = false;
			broadcast("/NOTICE 서버가 종료됩니다.");
			copy = new ArrayList<>(clients.values()); // 명단 복사본
		}
		// [14주차 추가] 전송 큐 : 종료 안내가 아직 큐에 있을 수 있으므로, 큐가 빌 때까지 최대 1초 기다린 뒤 소켓을 닫음
		long end = System.currentTimeMillis() + 1000;
		for (Client client : copy) {
			while (!client.outgoing.isEmpty() && System.currentTimeMillis() < end) {
				try {
					Thread.sleep(20);
				} catch (InterruptedException e) {
					break;
				}
			}
		}
		try {
			if (server != null) {
				server.close();
			}
		} catch (IOException ignored) {

		}
		for (Client client : copy) {
			try {
				client.socket.close();
			} catch (IOException ignored) {

			}
		}
	}

	// [12주차 추가] 서버 제어 창 : 상태 표시 + 종료 버튼
	private static void createControlWindow() {
		JFrame frame = new JFrame("CatchCatch 서버");
		JLabel status = new JLabel("실행 중 - TCP " + PORT);
		JButton stop = new JButton("서버 종료");

		// 버튼 클릭 시 수행
		stop.addActionListener(e -> {
			stop.setEnabled(false); // 두번 누르지 못하도록 비활성화
			status.setText("종료 중...");
			shutdown();
			frame.dispose(); // 창 닫기
		});

		JPanel panel = new JPanel();
		panel.add(status);
		panel.add(stop);
		frame.add(panel);

		frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);

		frame.pack(); // 내용을 크기에 맞게 창 크기 조절
		frame.setLocationRelativeTo(null);
		frame.setVisible(true); // 화면 표시
	}

	// [11주차 추가] 좌표가 그림판 안에 있는지 검사
	// x: 0 이상 580 미만, y: 0 이상 340 미만이면 true
	private static boolean inBoard(int x, int y) {
		return x >= 0 && x < BOARD_WIDTH && y >= 0 && y < BOARD_HEIGHT;
	}

	// [14주차 추가] 선 하나의 값 검사 (handleDraw에 있던 검사를 분리 -> handlePenDown에서도 사용)
	// - 시작점, 끝점이 둘 다 그림판 안인지
	// - 색이 16진수 6자리(RRGGBB)인지 ex) 000000(검정), FFFFFF(흰색 = 지우개)
	// - 굵기가 허용 범위 안인지
	private static boolean validLine(int x1, int y1, int x2, int y2, String color, int stroke) {
		return inBoard(x1, y1) && inBoard(x2, y2) && color.matches("[0-9A-Fa-f]{6}") && stroke >= MIN_STROKE
				&& stroke <= MAX_STROKE;
	}

	// [14주차 추가] 채팅·정답 글자 검사 : 비어 있지 않고, 200자 이하이고, 제어 문자(줄바꿈, 탭 등)가 없어야 함
	// 전에는 \n, \r만 막았으나, 탭이나 눈에 안 보이는 제어 문자도 화면을 어지럽히므로 함께 막음
	private static boolean validText(String text) {
		if (text.isEmpty() || text.length() > MAX_CHAT_LENGTH) {
			return false;
		}
		for (char c : text.toCharArray()) {
			if (Character.isISOControl(c)) {
				return false;
			}
		}
		return true;
	}

	// 접속자 한명당 적용
	private static class Client implements Runnable {
		final Socket socket;
		DataOutputStream out;
		String name; // 닉네임
		boolean joined; // 검사 통과 여부

		// [14주차 추가] 전송 큐
		// 전에는 send()가 writeUTF를 바로 호출했음. broadcast()는 서버 전체 잠금(ServerMain.class)을 잡은 채로
		// 한 명씩 send()를 부르므로, 한 사람이 메시지를 읽지 못하면(창 멈춤, 느린 네트워크) writeUTF가 멈추고
		// 잠금을 잡은 스레드도 멈춤 -> 잠금을 기다리는 채팅, 타이머, 정답 처리가 전부 같이 멈춤
		// 지금은 send()가 큐에 넣기만 하고 바로 끝남. 실제 전송은 사람마다 있는 전송 스레드(sender)가 함
		// -> 느린 사람은 자기 큐만 쌓이고, 다른 사람에게는 영향이 없음
		final BlockingQueue<String> outgoing = new ArrayBlockingQueue<>(QUEUE_LIMIT);
		Thread sender; // 전송 스레드 (입장 승인 후 시작)

		Client(Socket socket) {
			this.socket = socket;
		}

		public void run() {
			try (Socket s = socket;
					DataInputStream in = new DataInputStream(s.getInputStream());
					DataOutputStream writer = new DataOutputStream(s.getOutputStream())) {
				out = writer;
				s.setSoTimeout(5000); // 5초 이상 기다리면 예외처리
				String request = in.readUTF();
				if (!request.startsWith("/JOIN ")) {
					reject("JOIN_REQUIRED");
					return;
				}

				// ---------------- 검사 조건 ------------------ //
				// 1. 한글, 영문, 숫자 중 하나로 12자리까지 (정규식) / 공백 안됨
				name = request.substring(6).trim();
				synchronized (ServerMain.class) {
					// [14주차 추가] 서버 종료 중에는 받지 않음
					if (!running) {
						reject("SERVER_STOPPING");
						return;
					}
					if (!name.matches("[가-힣a-zA-Z0-9_]{1,12}")) {
						reject("INVALID_NAME");
						return;
					}
					// 2. 중복된 이름 검사
					if (clients.containsKey(name)) {
						reject("DUPLICATE_NAME");
						return;
					}
					// 3. 최대 인원 초과 여부 검사
					if (clients.size() >= MAX_PLAYER) {
						reject("ROOM_FULL");
						return;
					}
					// 4. [14주차 추가] 게임 중 입장 거부 (클라이언트가 "게임이 끝난 뒤 들어올 수 있어요"로 안내)
					if (gameRunning && !JOIN_DURING_GAME) {
						reject("GAME_IN_PROGRESS");
						return;
					}

					// --------- 검사 조건 통과 -> 등록 ---------- //
					clients.put(name, this); // 접속자 목록에 자기 자신 객체 추가
					joined = true; // 접속 완료 표시
					startSender(); // [14주차 추가] 이제부터 send()로 보낸 메시지는 전송 스레드가 보냄
					send("/JOIN_OK " + name); // 자신에게만 보냄 -> 승인 완료
					players(); // 전체에게 접속자 명단 broadcast
					if (gameRunning) {
						// JOIN_DURING_GAME이 true일 때만 여기로 옴 (보류 중인 기능)
						scores.putIfAbsent(name, 0); // [13주차 추가] 게임 진행 도중에 입장한 유저 -> 0점으로 점수판에 추가
					} else {
						lobbyReset(); // [14주차 추가] 대기실 인원이 바뀌었으므로 모두 다시 준비
					}
					broadcast("/NOTICE " + name + " 님이 입장했습니다.");
				}

				// ------------- 채팅 구현부 ----------------- //
				s.setSoTimeout(0); // 시간 제한 해제 (0 -> 무한대기)
				while (true) {
					String message = in.readUTF(); // 다음 메시지 올 때까지 대기
					if (message.startsWith("/CHAT ")) {
						String text = message.substring(6).trim();
						if (relaying()) { // [14주차 추가] 이어말하기 중에는 채팅 금지 (그림 내용을 말로 알려줄 수 있으므로)
							send("/ERROR RELAY_PRIVATE");
						} else if (validText(text)) { // [14주차 변경] 채팅 조건 검사를 validText()로 분리 (정답 검사에도 사용)
							if (!checkAnswer(text)) { // 정답이 아니다 -> 일반 채팅이라고 판정
								broadcast("/CHAT_MSG " + name + ": " + text); // 통과 -> 채팅 broadcast
							}
						} else
							send("/ERROR INVALID_CHAT");
					} else if (message.startsWith("/DRAW")) { // 선 하나 그리기
						handleDraw(message);
						// broadcast("/DRAW"); // 테스트용 (DRAW)
					} else if (message.startsWith("/CLEAR")) { // 선 하나 지우기
						handleClear(message);
						// broadcast("/CLEAR " + name + ": " + "님이 전체 삭제 하였습니다.");
					} else if (message.startsWith("/GUESS ")) {
						handleGuess(message);
					} else if (message.startsWith("/PEN_DOWN ")) { // 그리기 시작 (마우스 누름)
						handlePenDown(message);
					} else if (message.startsWith("/PEN_UP ")) { // 그리기 끝 (마우스 뗌)
						handlePenUp(message); // [14주차 변경] 획 이어짐 검사를 위해 획이 끝났음을 기록
					} else if (message.startsWith("/MODE ")) { // 게임 모드 변경
						handleMode(message.substring(6));
					} else if (message.equals("/READY")) {
						handleReady();
					} else if (message.startsWith("/RELAY_FINISH_DRAW ")) { // 이어말하기 그림 제출
						handleRelayFinish(message);
					} else {
						send("/ERROR UNKNOWN_COMMAND");
					}
				}
			} catch (IOException e) { // ---------- 퇴장 처리 ---------------- //
				System.out.println("Disconnected: " + name);
			} finally {
				if (sender != null) {
					sender.interrupt(); // [14주차 추가] 전송 스레드 정리 (take()에서 기다리던 스레드가 깨어나 끝남)
				}
				synchronized (ServerMain.class) {
					if (joined) { // joined로 실제로 접속했던 사람인지 확인하고, 그 경우에만 접속자 명단에서 지움 (동일 닉네임 퇴장 처리 방지)
						clients.remove(name); // 접속자 명단에서 제거
						if (clients.isEmpty()) {
							mode = "CLASSIC"; // [14주차 추가] 방이 비면 모드를 기본으로 되돌림 (다음 방장은 기본 모드에서 시작)
						}
						players();
						broadcast("/NOTICE " + name + " 님이 퇴장했습니다.");
						if (gameRunning) {
							handleLeave(); // 게임 중 -> 라운드 중단, 게임 종료 등을 결정
						} else if (running) {
							lobbyReset(); // [14주차 변경] 대기실 -> 인원이 바뀌었으므로 모두 다시 준비 (전에는 ready.clear()만 해서 버튼이 그대로였음)
						}
					}
				}
			}
		}

		// [14주차 추가] 입장 거부 메시지 : 큐를 거치지 않고 바로 보냄
		// 거부 후 바로 return하면 소켓이 닫히므로, 큐에 넣으면 전송 스레드가 보내기 전에 닫힐 수 있음
		// 아직 아무것도 받지 않은 새 연결에 짧은 메시지 하나만 보내므로, 잠금 안에서 바로 써도 멈추지 않음
		void reject(String code) {
			try {
				out.writeUTF("/ERROR " + code);
				out.flush();
			} catch (IOException ignored) {
			}
		}

		// [14주차 추가] 전송 스레드 시작 : 큐에서 하나씩 꺼내서 writeUTF
		// 큐가 비어 있으면 take()에서 기다림. 퇴장할 때 interrupt()로 깨워서 끝냄
		void startSender() {
			sender = new Thread(() -> {
				try {
					while (true) {
						String message = outgoing.take(); // 보낼 메시지가 올 때까지 대기
						out.writeUTF(message);
						out.flush();
					}
				} catch (IOException e) {
					closeSocket(); // 전송 실패 -> 소켓을 닫아 기존 퇴장 처리로
				} catch (InterruptedException e) {
					// 퇴장 처리에서 깨운 것 -> 그대로 종료
				}
			}, "sender-" + name);
			sender.setDaemon(true);
			sender.start();
		}

		void closeSocket() {
			try {
				socket.close(); // 닫으면 받는 스레드의 readUTF()가 예외로 깨어나서 퇴장 처리
			} catch (IOException ignored) {
			}
		}

		// ======================= [11주차 추가] 그림 처리 ======================= //

		// /DRAW 라운드 x1 y1 x2 y2 색 굵기
		// ex) /DRAW 1 10 20 15 25 000000 4
		// -> 1라운드, (10,20)에서 (15,25)까지, 검정색(000000), 굵기 4인 선
		// 마우스를 드래그하면 짧은 선이 계속 이어지는 방식이라, 선 하나 = 메시지 하나
		void handleDraw(String message) {
			// 1. 공백 기준으로 자르기 -> [/DRAW, 라운드, x1, y1, x2, y2, 색, 굵기] 총 8칸이어야 함
			String[] p = message.split(" ");
			if (p.length != 8) {
				send("/ERROR INVALID_DRAW");
				return;
			}
			try {
				// 2. 숫자로 바꾸기 -> 숫자가 아닌 글자가 섞여 있으면 NumberFormatException 발생 -> 아래 catch로
				int round = Integer.parseInt(p[1]);
				int x1 = Integer.parseInt(p[2]);
				int y1 = Integer.parseInt(p[3]);
				int x2 = Integer.parseInt(p[4]);
				int y2 = Integer.parseInt(p[5]);
				String color = p[6];
				int stroke = Integer.parseInt(p[7]);

				// 3. 값 검사 (하나라도 틀리면 오류) -> [14주차 변경] validLine()으로 분리 (handlePenDown에서도 사용)
				if (!validLine(x1, y1, x2, y2, color, stroke)) {
					send("/ERROR INVALID_DRAW");
					return;
				}

				// [14주차 변경] 권한 검사, 획 이어짐 검사, 전송을 한 잠금 안에서 처리
				// (검사와 전송 사이에 라운드가 끝나거나 다른 획이 끼어들지 않도록)
				synchronized (ServerMain.class) {
					// 그리기 권한 검사
					// [14주차 변경] 권한이 없으면 오류를 보내지 않고 무시
					// - 클라이언트는 NOT_DRAWER를 처리하지 않아 채팅창에 "/ERROR NOT_DRAWER"가 그대로 찍힘
					// - 라운드가 끝나는 순간까지 출제자가 그리고 있으면 정상 게임에서도 생김
					if (!canDraw(round)) {
						return;
					}
					// [14주차 추가] 획 이어짐 검사
					// 1) /PEN_DOWN 없이 온 /DRAW -> 무시 (제한 붓에서 획을 다 써서 /PEN_DOWN이 거부되어도,
					// 마우스를 끄는 동안 클라이언트는 /DRAW를 보낼 수 있으므로 오류 없이 무시)
					if (!penDown) {
						return;
					}
					// 2) 시작점이 바로 앞 선의 끝점과 다르거나, 획 도중에 색·굵기가 바뀜 -> 오류
					// (클라이언트는 앞 선의 끝점에서 다음 선을 시작하고, 한 획 동안 색·굵기를 바꾸지 않음)
					if (x1 != lastX || y1 != lastY || !color.equalsIgnoreCase(lastColor) || stroke != lastStroke) {
						send("/ERROR INVALID_DRAW");
						return;
					}
					lastX = x2; // 다음 선은 여기서 시작해야 함
					lastY = y2;

					// 4. 통과 -> 전송 (publishLine)
					publishLine(round, x1, y1, x2, y2, color, stroke);
				}

			} catch (NumberFormatException e) {
				send("/ERROR INVALID_DRAW");
			}
		}

		// [14주차 추가] 선 하나 전송
		// 받은 문자열을 그대로 넘기지 않고, 검사한 값으로 다시 조립해서 보냄
		// -> "+5"처럼 parseInt는 통과하지만 모양이 다른 값도 항상 같은 형식으로 정리됨
		// 색은 대문자로 통일 (ff0000 -> FF0000)
		// 반드시 synchronized 안에서
		void publishLine(int round, int x1, int y1, int x2, int y2, String color, int stroke) {
			String line = "/DRAW " + round + " " + x1 + " " + y1 + " " + x2 + " " + y2 + " " + color.toUpperCase()
					+ " " + stroke;
			if (mode.equals("RELAY")) { // 이어말하기 : 서버 그림판에 남기고, 그린 사람에게만 보냄
				drawCanvas(x1, y1, x2, y2, color, stroke);
				send(line);
			} else {
				broadcastDraw(line); // 그린 사람 포함 전원에게
			}
		}

		// [14주차 추가] /PEN_DOWN 라운드 x y 색 굵기
		// 점 = 시작과 끝이 같은 선
		// [14주차 변경] 전에는 /DRAW로 바꿔서 handleDraw()에 넘겼으나, 획 이어짐 검사가 생기면서 따로 처리
		// (/PEN_DOWN은 새 획의 시작이므로 이어짐 검사를 하지 않고, 대신 획의 시작점·색·굵기를 기록)
		void handlePenDown(String message) {
			String[] p = message.split(" "); // [/PEN_DOWN, 라운드, x, y, 색, 굵기]
			if (p.length != 6) {
				send("/ERROR INVALID_DRAW");
				return;
			}
			try {
				int round = Integer.parseInt(p[1]);
				int x = Integer.parseInt(p[2]);
				int y = Integer.parseInt(p[3]);
				String color = p[4];
				int stroke = Integer.parseInt(p[5]);

				// 1. 값 검사
				if (!validLine(x, y, x, y, color, stroke)) {
					send("/ERROR INVALID_DRAW");
					return;
				}
				synchronized (ServerMain.class) {
					// 2. 권한 검사 (권한이 없으면 무시)
					if (!canDraw(round)) {
						return;
					}
					// 3. [14주차 추가] 제한 붓 : 획을 시작할 때마다 1획 차감
					// [14주차 변경] 값 검사와 권한 검사를 모두 통과한 뒤에 차감
					// (전에는 차감을 먼저 해서, 그림판 밖 좌표처럼 그려지지 않는 요청에도 획이 줄었음)
					if (mode.equals("INK")) {
						if (ink == 0) {
							penDown = false;
							send("/ERROR INK_EMPTY"); // 다 썼으면 그리지 않고 끝냄
							return;
						}
						ink--;
						broadcast("/INK " + currentRound + " " + ink);
					}
					// 4. [14주차 추가] 새 획 시작 -> 이어짐 검사를 위해 시작점, 색, 굵기를 기록
					penDown = true;
					lastX = x;
					lastY = y;
					lastColor = color.toUpperCase();
					lastStroke = stroke;

					// 5. 점 하나 전송 (시작과 끝이 같은 선)
					publishLine(round, x, y, x, y, color, stroke);
				}
			} catch (NumberFormatException e) {
				send("/ERROR INVALID_DRAW");
			}
		}

		// [14주차 추가] /PEN_UP 라운드 : 획이 끝남 -> 다음 /DRAW는 새 /PEN_DOWN 뒤에만 받음
		void handlePenUp(String message) {
			String[] p = message.split(" "); // [/PEN_UP, 라운드]
			if (p.length != 2) {
				send("/ERROR INVALID_DRAW");
				return;
			}
			try {
				int round = Integer.parseInt(p[1]);
				synchronized (ServerMain.class) {
					if (canDraw(round)) { // 지금 그리는 사람의 /PEN_UP만 반영
						penDown = false;
					}
				}
			} catch (NumberFormatException e) {
				send("/ERROR INVALID_DRAW");
			}
		}

		// /CLEAR 라운드
		// ex) /CLEAR 1 -> 1라운드 그림판 전체 지우기
		void handleClear(String message) {
			String[] p = message.split(" ");
			if (p.length != 2) {
				send("/ERROR INVALID_CLEAR");
				return;
			}
			try {
				int round = Integer.parseInt(p[1]);
				synchronized (ServerMain.class) {
					if (!canDraw(round)) { // 출제자 + 현재 라운드만 지울 수 있음
						return; // [14주차 변경] 권한이 없으면 오류 없이 무시 (handleDraw와 같은 이유)
					}
					penDown = false; // [14주차 추가] 지우면 그리던 획도 끝난 것으로
					if (mode.equals("RELAY")) { // 이어말하기 : 서버 그림판도 지우고, 그린 사람에게만 보냄
						clearCanvas();
						send("/CLEAR " + round);
						return;
					}
					// 그린 사람 포함 전원에게 전달 (클라이언트는 서버에서 받은 /CLEAR로 지움)
					broadcastDraw("/CLEAR " + round);
					// 누가 지웠는지 전원에게 안내
					broadcast("/NOTICE " + name + " 님이 그림판을 지웠습니다."); // 안내는 NOTICE 프로토콜로
				}
			} catch (NumberFormatException e) {
				send("/ERROR INVALID_CLEAR");
			}
		}

		// [14주차 추가] /MODE 모드 : 대기실에서 방장만 변경 가능
		void handleMode(String newMode) {
			synchronized (ServerMain.class) {
				if (gameRunning || !name.equals(host())) {
					send("/ERROR MODE_LOCKED");
					return;
				}
				if (!newMode.equals("CLASSIC") && !newMode.equals("INK") && !newMode.equals("RELAY")) {
					send("/NOTICE 없는 모드입니다."); // [14주차 변경] 세 모드가 모두 생겨서 안내 문구 변경
					return;
				}
				if (newMode.equals(mode)) {
					return; // [14주차 추가] 같은 모드를 다시 누름 -> 바뀐 게 없으므로 준비를 초기화하지 않음
				}
				mode = newMode;
				lobbyReset(); // 모드가 바뀌면 모두 다시 준비 + /MODE + /LOBBY_RESET
			}
		}

		// [14주차 추가] /RELAY_FINISH_DRAW 차례번호 : 그림을 저장하고 다음 차례로
		void handleRelayFinish(String message) {
			synchronized (ServerMain.class) {
				// 이어말하기가 아니거나, 내 차례가 아니거나, 지난 차례의 제출 -> 무시
				if (!mode.equals("RELAY") || !name.equals(drawer)
						|| !message.equals("/RELAY_FINISH_DRAW " + relayId)) {
					return;
				}
				if (!drawn || !hasDrawing()) {
					send("/ERROR RELAY_EMPTY"); // 빈 그림은 제출 불가
					return;
				}
				try {
					ByteArrayOutputStream png = new ByteArrayOutputStream();
					ImageIO.write(canvas, "png", png); // 그림판 -> PNG
					pictures.add(Base64.getEncoder().encodeToString(png.toByteArray())); // PNG -> 문자열
					painters.add(name); // 누가 그렸는지도 같은 순서로 저장
				} catch (IOException e) {
					System.out.println("그림 저장 실패: " + e.getMessage());
					revealRelay("CANCELLED"); // 저장 실패 -> 지금까지 제출된 것만 공개
					return;
				}
				startRelayTurn();
			}
		}

		// [12주차 추가] /READY: 모두 준비하면 라운드 시작
		void handleReady() {
			synchronized (ServerMain.class) {
				if (gameRunning) { // [13주차 변경] 결과 화면 중에도 막는 걸로
					send("/ERROR ALREADY_PLAYING");
					return;
				}
				// [14주차 변경] 이미 준비한 사람이 또 누르면 안내를 다시 보내지 않음 (Set.add()는 이미 있으면 false)
				if (!ready.add(name)) {
					return;
				}
				broadcast("/NOTICE " + name + " 님이 준비했습니다.");
				if (clients.size() >= 2 && ready.size() == clients.size()) { // 2명 이상 + 전원 준비 시 시작 가능
					startGame(); // [13주차 변경] startRound -> startGame
				}
			}
		}

		// [13주차 변경] 채팅에 정답이 들어 있는지 검사 (정답 판정은 handleGuess가 함)
		// true -> 전체 채팅으로 보내지 않음
		// [14주차 변경] 정답이 들어 있으면 누가 보냈든 ANSWER_LEAK으로 차단
		// 전에는 아직 못 맞힌 사람의 채팅은 본인에게만 보여주었음. 하지만 이제 정답은 정답 입력칸(/GUESS)으로만 내므로,
		// 채팅에 정답을 쓰는 것은 누구든 정답을 퍼뜨리는 것과 같음 (클라이언트 안내: "정답은 채팅으로 보낼 수 없어요.")
		boolean checkAnswer(String text) {
			synchronized (ServerMain.class) {
				if (drawer == null || mode.equals("RELAY") || !text.contains(word)) {
					return false; // 일반 채팅 (이어말하기는 채팅 자체를 막으므로 여기까지 오지 않음)
				}
				send("/ERROR ANSWER_LEAK");
				return true;
			}
		}

		// [14주차 변경] /GUESS 라운드 정답 : 맞히면 등수 점수, 틀리면 감점
		void handleGuess(String message) {
			String[] p = message.split(" ", 3); // [/GUESS, 라운드, 정답]
			if (p.length != 3) {
				send("/ERROR INVALID_GUESS");
				return;
			}
			String text = p[2].trim();
			if (!validText(text)) { // [14주차 추가] 빈 답, 너무 긴 답, 줄바꿈 등이 들어간 답은 채팅과 같은 기준으로 거부
				send("/ERROR INVALID_GUESS");
				return;
			}
			synchronized (ServerMain.class) {
				// 1. 라운드 중이 아니거나, 지난 라운드의 답이거나, 출제자거나, 이미 맞힌 사람 -> 무시
				// [14주차 추가] 이어말하기에는 정답 맞히기가 없으므로 무시
				// [14주차 추가] 라운드 도중에 들어온 사람(roundPlayers에 없음)은 다음 라운드부터 참여
				if (drawer == null || mode.equals("RELAY") || !p[1].equals(String.valueOf(currentRound))
						|| name.equals(drawer) || solved.contains(name) || !roundPlayers.contains(name)) {
					return;
				}
				// 2. 오답 -> 감점 (쓴 내용은 공개하지 않음)
				if (!text.equals(word)) {
					scores.merge(name, SCORE_WRONG, Integer::sum);
					broadcast("/NOTICE " + name + " 님 오답! (" + SCORE_WRONG + ")");
					sendScore();
					return;
				}
				// 3. 정답 -> 등수 점수 (1등 100, 2등 70, 3등부터 40)
				int point = Math.max(40, SCORE_CORRECT - 30 * solved.size());
				scores.merge(name, point, Integer::sum);
				solved.add(name);
				broadcast("/NOTICE " + name + " 님 정답! (" + solved.size() + "등 +" + point + ")");

				// 4. 전원 정답이면 라운드 종료, 아니면 점수만 갱신
				if (allSolved()) {
					endRound();
				} else {
					sendScore();
				}
			}
		}

		// [12주차 추가] 그리기 권한 : 라운드 진행 중 + 출제자 본인 + 현재 라운드 번호
		// [14주차 변경] 이어말하기는 라운드 번호 대신 차례 번호(relayId)로 비교
		boolean canDraw(int round) {
			synchronized (ServerMain.class) {
				if (drawer == null || !name.equals(drawer)) {
					return false;
				}
				return round == (mode.equals("RELAY") ? relayId : currentRound);
			}
		}

		// ====================================================================== //

		// 전체가 아니라 한 명에게만 보내는 메서드
		// [14주차 변경] writeUTF를 바로 하지 않고 큐에 넣기만 함 -> 실제 전송은 전송 스레드(startSender)가 함
		// - 전에는 synchronized로 한 번에 한 스레드만 쓰게 했음. 지금은 이 사람에게 쓰는 스레드가 전송 스레드 하나뿐이고,
		// 큐(BlockingQueue)가 여러 스레드의 offer()를 안전하게 받아 주므로 synchronized가 필요 없음
		// - 큐는 넣은 순서대로 꺼내므로 메시지 순서도 그대로 지켜짐
		void send(String message) {
			if (!outgoing.offer(message)) { // offer() : 큐가 가득 차 있으면 기다리지 않고 바로 false
				// QUEUE_LIMIT개가 쌓일 동안 하나도 못 보냄 = 메시지를 읽지 못하는 사람
				// -> 연결을 끊음. 받는 스레드의 readUTF()가 예외로 깨어나서 기존 퇴장 처리를 그대로 실행
				System.out.println(name + " 님의 전송 대기열이 가득 차 연결을 끊습니다.");
				closeSocket();
			}
		}
	}
}
