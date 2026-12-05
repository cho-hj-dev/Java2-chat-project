package thread;

import app.Application;
import dao.ChatDao;
import domain.ChatRoom;
import domain.User;
import domain.Member;
import domain.RoomType;
import java.util.Optional;
import dto.request.*;
import dto.response.*;
import dto.type.DtoType;
import dto.type.MessageType;
import exception.ChatRoomExistException;
import exception.ChatRoomNotFoundException;
import exception.UserNotFoundException;
import service.ChatService;
import service.ForbiddenWordService;
import dao.RoomForbiddenWordDao;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.Socket;
import java.util.List;
import java.util.Set;

import security.PasswordHasher;
import storage.ProfileImageStore;
import java.awt.image.BufferedImage;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import dao.UserDao;
import java.sql.SQLException;

import db.DBConnection;
import service.SignupEmailService;
import java.sql.Connection;

import service.WeatherService;
import service.AddressSearchService;
import service.MentionService;

import service.ScheduleService;

import dao.ChatMessageDao;
import dao.ChatHistoryDao;
import dao.ChatSearchDao;
import dao.EmoticonAssetDao;

import dao.ChatAttachmentDao;
import service.FileUploadSession;

import dao.ImageGalleryDao;

import dao.ChatReplyDao;
import dao.AdminRoomDao;
import dao.AdminMessageDao;
import dao.AdminUserDao;

public class ServerThread extends Thread {

    Socket socket; // 담당자 (not 문지기)

    ChatService chatService;
    private User loggedInUser;
    private final ChatMessageDao chatMessageDao = new ChatMessageDao();
    private final MentionService mentionService = new MentionService();
    private final ChatHistoryDao chatHistoryDao = new ChatHistoryDao();
    private final ChatSearchDao chatSearchDao = new ChatSearchDao();
    private final ImageGalleryDao imageGalleryDao = new ImageGalleryDao();
    private final EmoticonAssetDao emoticonAssetDao =
            new EmoticonAssetDao();
    
    private final ChatAttachmentDao chatAttachmentDao =
            new ChatAttachmentDao();

    // 접속자 한 명이 현재 보내는 파일 하나만 보관한다.
    private FileUploadSession pendingUpload;
    
 // 클라이언트가 임의의 내용 대신 정해진 이모티콘 ID만 보내도록 제한한다.
    private static final Set<String> VALID_EMOTICON_IDS = Set.of(
            "SMILE", "LAUGH", "WINK", "SAD", "ANGRY", "HEART",
            "GIF_01", "GIF_02", "GIF_03");
    
    //(7주차) 모든 접속 스레드가 같은 날씨 결과를 사용해야 10분 캐시가 작동한다.
    private static final WeatherService WEATHER_SERVICE =
            new WeatherService();
    private static final AddressSearchService ADDRESS_SEARCH_SERVICE =
            new AddressSearchService();
    
    private final ChatReplyDao chatReplyDao = new ChatReplyDao();

    public ServerThread(Socket socket, ChatService chatService) {
        this.socket = socket;
        this.chatService = chatService;
    }

    @Override
    public void run() {
        // Keep one reader so buffered messages are not discarded between requests.
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(socket.getInputStream()))) {
            String str;
            while ((str = reader.readLine()) != null) {
                String[] token = str.split(":", 2);
                if (token.length != 2) continue;
                DtoType type;
                try {
                    type = DtoType.valueOf(token[0]);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (loggedInUser == null && type != DtoType.LOGIN
                        && type != DtoType.SIGNUP 
                        && type != DtoType.CHECK_ID
                        && type != DtoType.CHECK_NICKNAME
                        && type != DtoType.ADDRESS_SEARCH
                        && type != DtoType.PROFILE_GET
                        && type != DtoType.PROFILE_UPDATE
                        && type != DtoType.EMAIL_CODE
                        && type != DtoType.ACCOUNT_RECOVERY) { //가입 전에도 인증 메일을 요청해야 한다.
                    sendLoginResult(LoginResultResponse.Status.INVALID_CREDENTIALS, "", "");
                    continue;
                }
                processReceiveMessage(type, token[1]);
            }
        } catch (Exception e) {
            // Do not log request contents, which can contain credentials.
            System.err.println("Client connection ended: " + e.getClass().getSimpleName());
        } finally {
            synchronized (chatService) {
                if (loggedInUser != null) {
                    chatService.getChatRoom(ChatDao.LOBBY_CHAT_NAME).removeUser(loggedInUser);
                    chatService.getChatRooms().forEach(room -> room.removeUser(loggedInUser));
                    chatService.getUsers().remove(loggedInUser);
                    loggedInUser = null;
                }
            }
            Application.sockets.remove(socket);
            try {
                socket.close();
            } catch (IOException e) {
                System.err.println("Socket close failed.");
            }
        }
    }

    private void sendLoginResult(LoginResultResponse.Status status,
                                 String loginId, String nickname) throws IOException {
        sendLoginResult(status, loginId, nickname, "USER");
    }

    private void sendLoginResult(LoginResultResponse.Status status,
                                 String loginId, String nickname,
                                 String userRole) throws IOException {
        PrintWriter writer = new PrintWriter(socket.getOutputStream(), true);
        writer.println(new LoginResultResponse(status, loginId, nickname, userRole));
        if (writer.checkError()) throw new IOException("Login response send failed.");
    }

    private User authenticateLogin(String message) throws IOException {
        if (loggedInUser != null) {
            sendLoginResult(LoginResultResponse.Status.ALREADY_LOGGED_IN, "", "");
            return null;
        }
        Optional<Member> member;
        try {
            LoginRequest request = new LoginRequest(message);
            if (!request.getId().matches("[A-Za-z0-9_]{4,20}")
                    || request.getPassword().isEmpty()
                    || request.getPassword().length() > 20) {
                sendLoginResult(LoginResultResponse.Status.INVALID_CREDENTIALS, "", "");
                return null;
            }
            char[] password = request.getPassword().toCharArray();
            try {
                member = new UserDao().authenticate(request.getId(), password);
            } finally {
                Arrays.fill(password, '\0');
            }
        } catch (IllegalArgumentException e) {
            sendLoginResult(LoginResultResponse.Status.INVALID_CREDENTIALS, "", "");
            return null;
        } catch (SQLException | GeneralSecurityException e) {
            System.err.println("Login processing failed: " + e.getClass().getSimpleName());
            sendLoginResult(LoginResultResponse.Status.ERROR, "", "");
            return null;
        }
        if (member.isEmpty()) {
            sendLoginResult(LoginResultResponse.Status.INVALID_CREDENTIALS, "", "");
            return null;
        }
        // Check and register under the shared service lock to avoid duplicate logins.
        synchronized (chatService) {
            boolean alreadyOnline = chatService.getUsers().stream()
                    .anyMatch(user -> user.getId().equals(member.get().getLoginId()));
            if (alreadyOnline) {
                sendLoginResult(LoginResultResponse.Status.ALREADY_LOGGED_IN, "", "");
                return null;
            }
            loggedInUser = new User(socket, member.get());
            chatService.addUser(loggedInUser);
            chatService.enterLobby(loggedInUser);
            return loggedInUser;
        }
    }
    
    private SignupResponse.Status registerMember(String message) {
        String imagePath = null;
        boolean stored = false;

        try {
            SignupRequest request = new SignupRequest(message);
            String loginId = request.getLoginId();
            String password = request.getPassword();
            String nickname = request.getNickname().trim();
            String postalCode = request.getPostalCode().trim();
            String address = request.getAddress().trim();
            String addressDetail = request.getAddressDetail().trim();
            String email = SignupEmailService.normalizeEmail(request.getEmail());
            String emailCode = request.getEmailCode();
            long verificationId = request.getVerificationId();

            boolean hasAddress = !postalCode.isEmpty()
                    || !address.isEmpty() || !addressDetail.isEmpty();
            boolean validAddress = (!hasAddress
                    || (postalCode.matches("[0-9]{5}") && !address.isEmpty()))
                    && address.length() <= 255
                    && addressDetail.length() <= 255
                    && !java.util.regex.Pattern.compile("\\p{Cntrl}")
                            .matcher(address + addressDetail).find();

            boolean validId = loginId.matches("[A-Za-z0-9_]{4,20}");
            boolean validPassword = password.matches(
                    "^(?=.*[A-Za-z])(?=.*[0-9])(?=.*[^A-Za-z0-9\\s])\\S{8,20}$");
            boolean validNickname =
                    nickname.matches("[^,:\\p{Cntrl}]{1,50}");

            if (!validId || !validPassword || !validNickname
                    || !validAddress || !SignupEmailService.validEmail(email)) {
                return SignupResponse.Status.INVALID_INPUT;
            }

            SignupEmailService emailService = new SignupEmailService();

            // 화면에서 이미 확인했더라도 가입 요청에서 다시 검증한다.
            // 잘못된 번호라면 기존 검증 메서드가 시도 횟수를 기록한다.
            if (!emailService.verifySignupCode(
                    verificationId, email, emailCode)) {
                return SignupResponse.Status.INVALID_EMAIL_CODE;
            }

            BufferedImage image =
                    ProfileImageStore.decode(request.getProfileImage());

            char[] passwordChars = password.toCharArray();
            String passwordHash;
            try {
                passwordHash = PasswordHasher.hash(passwordChars);
            } finally {
                Arrays.fill(passwordChars, '\0');
            }

            imagePath = ProfileImageStore.save(image);

            try (Connection connection = DBConnection.getConnection()) {
                connection.setAutoCommit(false);

                try {
                    // 동시 요청이나 번호 재사용을 막기 위해 트랜잭션 안에서 재확인한다.
                    if (!emailService.consumeSignupCode(
                            connection, verificationId, email, emailCode)) {
                        connection.rollback();
                        return SignupResponse.Status.INVALID_EMAIL_CODE;
                    }

                    int inserted = new UserDao().insertVerified(
                            connection, loginId, passwordHash, nickname,
                            postalCode, address, addressDetail,
                            imagePath, email);

                    if (inserted != 1) {
                        connection.rollback();
                        return SignupResponse.Status.ERROR;
                    }

                    connection.commit();
                    stored = true;
                    return SignupResponse.Status.SUCCESS;

                } catch (Exception e) {
                    connection.rollback();
                    throw e;
                }
            }

        } catch (IllegalArgumentException e) {
            return SignupResponse.Status.INVALID_INPUT;

        } catch (SQLException e) {
            if (e.getErrorCode() == 1062) {
                String detail = e.getMessage();
                if (detail != null && detail.contains("uq_users_nickname")) {
                    return SignupResponse.Status.DUPLICATE_NICKNAME;
                }
                if (detail != null && detail.contains("uq_users_email")) {
                    return SignupResponse.Status.DUPLICATE_EMAIL;
                }
                return SignupResponse.Status.DUPLICATE_ID;
            }
            System.err.println("회원가입 DB 오류 코드: " + e.getErrorCode());
            return SignupResponse.Status.ERROR;

        } catch (Exception e) {
            System.err.println(
                    "회원가입 처리 실패: " + e.getClass().getSimpleName());
            return SignupResponse.Status.ERROR;

        } finally {
            if (!stored && imagePath != null) {
                try {
                    ProfileImageStore.delete(imagePath);
                } catch (IOException e) {
                    System.err.println("실패한 가입의 사진 정리 필요: " + imagePath);
                }
            }
        }
    }

    private void processReceiveMessage(DtoType type, String message)
            throws UserNotFoundException, ChatRoomNotFoundException, ChatRoomExistException, IOException {
        switch (type) {
        case ADMIN_USER_LIST: {
            sendAdminUsers(message);
            break;
        }
        case ADMIN_USER_DELETE: {
            changeAdminUser(message, true);
            break;
        }
        case ADMIN_USER_RESTORE: {
            changeAdminUser(message, false);
            break;
        }
        case ADMIN_WORD_LIST: {
            sendAdminWords(message);
            break;
        }
        case ADMIN_WORD_ADD: {
            changeAdminWord(message, true);
            break;
        }
        case ADMIN_WORD_REMOVE: {
            changeAdminWord(message, false);
            break;
        }
	        case ADMIN_MESSAGE_LIST: {
	            sendAdminMessages(message);
	            break;
	        }
	        case ADMIN_MESSAGE_DELETE: {
	            deleteAdminMessage(message);
	            break;
	        }
	        case CHAT_HISTORY_GET: {
	            try {
	                String roomName = decodeReplyField(message);
	                ChatRoom room = chatService.getChatRoom(roomName);
	                if (room != null && room.getUsers().contains(loggedInUser)) {
	                    sendRecentHistory(roomName);
	                }
	            } catch (IllegalArgumentException e) {
	                // 잘못된 방 이름은 조회하지 않는다.
	            }
	            break;
	        }
	        case ADMIN_ROOM_CLOSE: {
	            closeAdminRoom(message);
	            break;
	        }
        case ADMIN_ROOM_REOPEN: {
            reopenAdminRoom(message);
            break;
        }
	        case ADMIN_ROOM_LIST: {
	            sendAdminRooms(message);
	            break;
	        }
	        case ADMIN_ROOM_MEMBERS: {
	            sendAdminRoomMembers(message);
	            break;
	        }
	        case ADMIN_ACCESS: {
	            String status = "DENIED";
	            if (loggedInUser != null && message.isEmpty()) {
	                try {
	                    status = new UserDao().isAdmin(loggedInUser.getMemberId())
	                            ? "OK" : "DENIED";
	                } catch (SQLException e) {
	                    System.err.println("관리자 권한 조회 DB 오류 코드: "
	                            + e.getErrorCode());
	                    status = "ERROR";
	                }
	            }
	            writeResponse(socket, DtoType.ADMIN_ACCESS_RESULT + ":" + status);
	            break;
	        }
	        case FILE_GET: {
	            handleFileGet(message);
	            break;
	        }
        
	        case FILE_START: {
	            handleFileStart(message);
	            break;
	        }
	        case FILE_CHUNK: {
	            handleFileChunk(message);
	            break;
	        }
	        case FILE_END: {
	            handleFileEnd(message);
	            break;
	        }
	        
	        case GALLERY_LIST: {
	            handleGalleryList(message);
	            break;
	        }
	        
	        case GALLERY_GET: {
	            handleGalleryGet(message);
	            break;
	        }
        
	        case CHAT_SEARCH: {
	            handleChatSearch(message);
	            break;
	        }
	        case SCHEDULE: {
	            // 사용자 ID는 요청 본문이 아니라 로그인한 소켓에서 가져온다.
	            String result = new ScheduleService().handle(
	                    loggedInUser.getMemberId(), message);
	
	            writeResponse(
	                    socket,
	                    DtoType.SCHEDULE_RESULT + ":" + result);
	            break;
	        }
	        
        case WEATHER_SEARCH: {
            String status = "OK";
            List<WeatherService.Location> locations = List.of();
            try {
                String keyword = new String(java.util.Base64.getDecoder().decode(message),
                        java.nio.charset.StandardCharsets.UTF_8);
                locations = WEATHER_SERVICE.searchLocations(keyword);
            } catch (IllegalArgumentException exception) {
                status = "INVALID";
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                status = "ERROR";
            } catch (IOException | IllegalStateException exception) {
                status = "ERROR";
            }
            StringBuilder response = new StringBuilder("WEATHER_SEARCH_RESULT:").append(status);
            for (WeatherService.Location location : locations) {
                response.append(',').append(java.util.Base64.getEncoder().encodeToString(
                        location.name().getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                        .append(',').append(location.latitude())
                        .append(',').append(location.longitude());
            }
            writeResponse(socket, response.toString());
            break;
        }
        case WEATHER: {
	            // 로그인한 사용자만 날씨를 요청할 수 있다.
	            // 기존 run() 메서드의 로그인 검사도 이 요청에 적용된다.
	            try {
                WeatherService.WeatherInfo weather;
                if (message.isBlank()) {
                    weather = WEATHER_SERVICE.getCurrentWeather();
                } else {
                    String[] parts = message.split(",", 3);
                    if (parts.length != 3) throw new IllegalArgumentException();
                    double latitude = Double.parseDouble(parts[0]);
                    double longitude = Double.parseDouble(parts[1]);
                    String name = new String(java.util.Base64.getDecoder().decode(parts[2]),
                            java.nio.charset.StandardCharsets.UTF_8);
                    weather = WEATHER_SERVICE.getWeather(latitude, longitude, name);
                }
	
	                // 지역명과 설명은 쉼표 등이 들어갈 수 있어 Base64로 전송한다.
	                String city = java.util.Base64.getEncoder()
	                        .encodeToString(weather.city().getBytes(
	                                java.nio.charset.StandardCharsets.UTF_8));
	                String description = java.util.Base64.getEncoder()
	                        .encodeToString(weather.description().getBytes(
	                                java.nio.charset.StandardCharsets.UTF_8));
	
	                writeResponse(socket,
	                        "WEATHER_RESULT:OK,"
	                        + city + ","
	                        + weather.temperature() + ","
	                        + description);
	            } catch (InterruptedException exception) {
	                Thread.currentThread().interrupt();
	                writeResponse(socket, "WEATHER_RESULT:ERROR");
	            } catch (IOException | IllegalStateException | IllegalArgumentException exception) {
	                // API 키나 요청 URL은 출력하지 않고 오류 종류만 기록한다.
	                System.err.println("날씨 조회 실패: "
	                        + exception.getClass().getSimpleName());
	                writeResponse(socket, "WEATHER_RESULT:ERROR");
	            }
	            break;
	        }
        
	        case ACCOUNT_RECOVERY: {
	            handleAccountRecovery(message);
	            break;
	        }
        
	        case EMAIL_CODE: {
	            handleEmailCode(message);
	            break;
	        }
	        
        	case PROFILE_GET: {
        		sendProfile(message);
        		break;
        	}

            case PUBLIC_PROFILE_GET: {
                sendPublicProfile(message);
                break;
            }
        	
        	case PROFILE_UPDATE: {
        	    updateProfile(message);
        	    break;
        	}
        	
	        case CHECK_ID: {
	            String loginId = message.trim();
	            CheckIdResponse.Status status;
	
	            if (!loginId.matches("[A-Za-z0-9_]{4,20}")) { // id는 영문, 숫자, 밑줄만 허용(4~20)
	                status = CheckIdResponse.Status.ERROR;
	            } else {
	                try {
	                    boolean exists = new UserDao()
	                            .findByLoginId(loginId)
	                            .isPresent();
	
	                    status = exists
	                            ? CheckIdResponse.Status.DUPLICATE
	                            : CheckIdResponse.Status.AVAILABLE;
	                } catch (SQLException e) {
	                    e.printStackTrace();
	                    status = CheckIdResponse.Status.ERROR;
	                }
	            }
	
	            PrintWriter writer =
	                    new PrintWriter(socket.getOutputStream(), true);
	            writer.println(new CheckIdResponse(loginId, status));
	            break;
	        }
	        
        
            case ADDRESS_SEARCH: {
                long requestId = 0;
                String status = "ERROR";
                int total = 0;
                List<AddressSearchService.Address> addresses = List.of();
                try {
                    String[] parts = message.split(",", 3);
                    if (parts.length != 3) throw new IllegalArgumentException();
                    requestId = Long.parseLong(parts[0]);
                    int page = Integer.parseInt(parts[1]);
                    String keyword = new String(java.util.Base64.getDecoder().decode(parts[2]),
                            java.nio.charset.StandardCharsets.UTF_8);
                    AddressSearchService.Result result =
                            ADDRESS_SEARCH_SERVICE.search(keyword, page);
                    total = result.totalCount();
                    addresses = result.addresses();
                    status = "OK";
                } catch (IllegalStateException e) {
                    status = "NO_KEY";
                } catch (IllegalArgumentException e) {
                    status = "INVALID";
                } catch (Exception e) {
                    System.err.println("주소 검색 실패: "
                            + e.getClass().getSimpleName());
                }
                StringBuilder reply = new StringBuilder("ADDRESS_SEARCH_RESULT:")
                        .append(requestId).append(',').append(status)
                        .append(',').append(total);
                for (AddressSearchService.Address address : addresses) {
                    reply.append(',').append(address.zipNo()).append(',')
                            .append(java.util.Base64.getEncoder().encodeToString(
                                    address.roadAddress().getBytes(
                                            java.nio.charset.StandardCharsets.UTF_8)));
                }
                new PrintWriter(socket.getOutputStream(), true).println(reply);
                break;
            }

            case CHECK_NICKNAME: {
                String nickname = "";
                String status;
                try {
                    nickname = new String(java.util.Base64.getDecoder().decode(message),
                            java.nio.charset.StandardCharsets.UTF_8).trim();
                    if (!nickname.matches("[^,:\\p{Cntrl}]{1,50}")) {
                        status = "INVALID";
                    } else {
                        status = new UserDao().nicknameExists(nickname)
                                ? "DUPLICATE" : "AVAILABLE";
                    }
                } catch (IllegalArgumentException e) {
                    nickname = "";
                    status = "INVALID";
                } catch (SQLException e) {
                    status = "ERROR";
                }
                String encoded = java.util.Base64.getEncoder().encodeToString(
                        nickname.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                new PrintWriter(socket.getOutputStream(), true).println(
                        "CHECK_NICKNAME:" + encoded + "," + status);
                break;
            }

	        case SIGNUP: {
	            SignupResponse.Status status = registerMember(message);
	            PrintWriter signupWriter =
	                    new PrintWriter(socket.getOutputStream(), true);
	            signupWriter.println(new SignupResponse(status));
	            break;
	        }
	        
            case LOGIN: {
                synchronized (chatService) {
                    User user = authenticateLogin(message);
                    if (user == null) {
                        break;
                    }

                    sendLoginResult(
                            LoginResultResponse.Status.SUCCESS,
                            user.getId(),
                            user.getName(),
                            user.getUserRole());
                    
                    // 클라이언트가 이전 대화를 그리기 전에 DB의 이모티콘 이미지를 보낸다.
                    sendEmoticonAssets();

                    // 다른 접속자에게 로비 입장을 알린다.
                    sendMessage(new MessageResponse(
                            MessageType.ENTER,
                            ChatDao.LOBBY_CHAT_NAME,
                            user.getName(),
                            user.getEnterString()));

                    // 로그인한 회원에게 DB 참여 관계에 맞는 방 목록을 보낸다.
                    List<ChatRoom> chatRooms = visibleRoomsFor(user);
                    List<User> users = chatService.getUsers();
                    sendMessage(new InitDataResponse(chatRooms, users));

                    sendMessage(new UserListResponse(
                            ChatDao.LOBBY_CHAT_NAME,
                            chatService.getUsers()));

                    // 로그인 직후 로비의 이전 대화를 보낸다.
                    sendRecentHistory(ChatDao.LOBBY_CHAT_NAME);
                }
                break;
            }
            
            case REPLY_MESSAGE: {
                handleReplyMessage(message);
                break;
            }

            case MESSAGE: {
                synchronized (chatService) {
                // 클라이언트가 보낸 채팅 또는 그림 메시지를 해석한다.
                MessageResponse received = new MessageResponse(message);
                ChatRoom targetRoom =
                        chatService.getChatRoom(received.getChatRoomName());

                // 로그인한 사용자가 실제로 이 방에 들어와 있는지 확인한다.
                if (loggedInUser == null || targetRoom == null
                        || !targetRoom.getUsers().contains(loggedInUser)) {
                    break;
                }
                
	             // 귓속말은 방 전체에 전송하지 않고 지정한 참여자에게만 보낸다.
	             // 요청 본문 형식: 수신자ID|Base64(메시지)
	             if (received.getMessageType() == MessageType.WHISPER) {
	                 String[] whisperParts = received.getMessage().split("\\|", 2);
	                 if (whisperParts.length != 2) {
	                     break;
	                 }
	
	                 String targetId = whisperParts[0];
	                 String whisperText;
	
	                 try {
	                     whisperText = new String(
	                             java.util.Base64.getDecoder().decode(whisperParts[1]),
	                             java.nio.charset.StandardCharsets.UTF_8);
	                 } catch (IllegalArgumentException exception) {
	                     break;
	                 }
	
	                 // 빈 메시지, 지나치게 긴 메시지, 줄바꿈이 포함된 요청은 거부한다.
	                 if (whisperText.isBlank()
	                         || whisperText.length() > 2000
	                         || whisperText.indexOf('\n') >= 0
	                         || whisperText.indexOf('\r') >= 0) {
	                     break;
	                 }
	
	                 User recipient = null;
	                 for (User roomUser : targetRoom.getUsers()) {
	                     if (roomUser.getId().equals(targetId)) {
	                         recipient = roomUser;
	                         break;
	                     }
	                 }
	
	                 // 수신자가 현재 이 방의 참여자인지 서버에서 다시 확인한다.
	                 if (recipient == null || recipient == loggedInUser) {
	                     break;
	                 }
	
	                 try {
	                     whisperText = new ForbiddenWordService().filter(
	                             targetRoom.getName(), whisperText);
	                 } catch (SQLException exception) {
	                     System.err.println("금칙어 조회 실패: " + exception.getErrorCode());
	                     break;
	                 }
	                 MessageResponse whisper = new MessageResponse(
	                         MessageType.WHISPER,
	                         targetRoom.getName(),
	                         loggedInUser.getName(),
	                         whisperText);
	                 
	                 // 수신자에게 전달하기 전에 귓속말과 수신자 ID를 저장한다.
	                 try {
	                     chatMessageDao.save(
	                             targetRoom.getName(),
	                             loggedInUser.getMemberId(),
	                             recipient.getMemberId(),
	                             MessageType.WHISPER,
	                             whisperText);
	                 } catch (SQLException exception) {
	                     System.err.println(
	                             "귓속말 저장 실패: "
	                             + exception.getClass().getSimpleName());
	                     break;
	                 }
	
	                 // 기존 sendMessage(outgoing)은 방 전체로 보내므로 여기서는 사용하지 않는다.
	                 writeResponse(recipient.getSocket(), whisper);
	                 writeResponse(socket, DtoType.WHISPER_SENT + ":"
	                         + encodeReplyField(targetRoom.getName()) + ","
	                         + encodeReplyField(recipient.getName()) + ","
	                         + encodeReplyField(whisperText));
	                 break;
	             }
	             
	             // 이모티콘은 그림 데이터가 아닌 짧은 ID만 DB에 저장한다.
	             if (received.getMessageType() == MessageType.EMOTICON
	                     && !VALID_EMOTICON_IDS.contains(received.getMessage())) {
	                 System.err.println("지원하지 않는 이모티콘 ID를 거부했습니다.");
	                 break;
	             }

                // 이미지라면 크기와 PNG 형식을 검사한다.
                if (received.getMessageType() == MessageType.IMAGE
                        && !isValidDrawing(received.getMessage())) {
                    System.err.println("잘못된 그림 메시지를 거부했습니다.");
                    break;
                }
                
	             // 일반 채팅, 그림, 이모티콘을 DB에 저장한 뒤 방에 전달한다.
	             // 귓속말은 위 분기에서 별도로 처리했다.
	             if (received.getMessageType() != MessageType.CHAT
	                     && received.getMessageType() != MessageType.IMAGE
	                     && received.getMessageType() != MessageType.EMOTICON) {
	                 break;
	             }
		
	             String filteredText = received.getMessage();
	             if (received.getMessageType() == MessageType.CHAT) {
	                 try {
	                     filteredText = new ForbiddenWordService().filter(
	                             targetRoom.getName(), filteredText);
	                 } catch (SQLException exception) {
	                     System.err.println("금칙어 조회 실패: " + exception.getErrorCode());
	                     break;
	                 }
	             }
	             // 현재 이 방에 입장한 회원의 닉네임과 로그인 ID만
	             // 멘션 대상으로 인정한다. 클라이언트가 대상 ID를 지정하지 않는다.
	             Set<Integer> mentionedUserIds =
	                     received.getMessageType() == MessageType.CHAT
	                     ? mentionService.findTargets(
	                             filteredText,
	                             new java.util.ArrayList<>(targetRoom.getUsers()))
	                     : Set.of();

	             long savedMessageId;
	             try {
	                 savedMessageId = chatMessageDao.save(
	                         targetRoom.getName(),
	                         loggedInUser.getMemberId(),
	                         null,
	                         received.getMessageType(),
	                         filteredText,
	                         mentionedUserIds);
	             } catch (SQLException | IllegalArgumentException exception) {
	                 System.err.println("메시지 저장 실패: "
	                         + exception.getClass().getSimpleName());
	                 break;
	             }

	             if (received.getMessageType() == MessageType.CHAT) {
	            	    // ID와 발신자의 로그인 ID까지 함께 보낸다.
	            	    // 발신자에게도 보내므로 화면에는 이 응답을 받았을 때 한 번만 표시한다.
	            	    String storedChat =
	            	            "STORED_CHAT:"
	            	            + encodeReplyField(targetRoom.getName()) + ","
	            	            + savedMessageId + ","
	            	            + encodeReplyField(loggedInUser.getId()) + ","
	            	            + encodeReplyField(loggedInUser.getName()) + ","
	            + encodeReplyField(filteredText);

	            	    for (User roomUser :
	            	            new java.util.ArrayList<>(targetRoom.getUsers())) {
                        // 보낸 사람은 제외하고 실제 멘션된 상대방만 강조한다.
	            	        writeResponse(roomUser.getSocket(),
                                storedChat + ","
                                + (roomUser != loggedInUser
                                    && mentionedUserIds.contains(
                                            roomUser.getMemberId())));
	            	    }
	            	} else {
	            	    MessageResponse outgoing = new MessageResponse(
	            	            received.getMessageType(),
	            	            targetRoom.getName(),
	            	            loggedInUser.getName(),
                            filteredText);
	            	    sendMessage(outgoing);
	            	}
                }
                // MESSAGE 처리가 끝나면 다음 CREATE_CHAT 분기로 진행하지 않는다.
                break;
            }
                
            case CREATE_CHAT: {
                try {
                    CreateChatRoomRequest request =
                            new CreateChatRoomRequest(message);

                    // 생성자는 요청에 적힌 ID가 아니라 이 소켓에서 로그인한 사용자다.
                    if (!loggedInUser.getId().equals(request.getUserId())) {
                        break;
                    }

                    User target = null;
                    if (request.getRoomType() == RoomType.DIRECT) {
                        // 1:1 상대는 현재 접속 중인 사용자여야 한다.
                        target = chatService.getUser(request.getTargetUserId());
                    }

                    ChatRoom room = chatService.createChatRoom(
                            request.getName(),
                            request.getRoomType(),
                            loggedInUser,
                            target);

                    CreateChatRoomResponse created =
                            new CreateChatRoomResponse(room);

                    if (room.getType() == RoomType.DIRECT) {
                        // 1:1 방 이름은 생성자와 지정한 상대에게만 전달한다.
                        writeResponse(loggedInUser.getSocket(), created);
                        writeResponse(target.getSocket(), created);
                    } else {
                    	// 그룹방도 참여자에게만 목록을 보여준다.
                        // 다른 사용자는 초대를 수락한 뒤 목록에 추가된다.
                        writeResponse(loggedInUser.getSocket(), created);
                    }

                    // 생성자는 곧 방 화면을 열므로 참여자 목록을 보내준다.
                    // 상대는 아직 방 화면을 열지 않았으므로 여기서는 보내지 않는다.
                    writeResponse(socket, new UserListResponse(
                            room.getName(),
                            new java.util.ArrayList<>(room.getUsers())));

                } catch (IllegalArgumentException
                        | ChatRoomExistException exception) {
                    System.err.println(
                            "채팅방 생성 실패: "
                            + exception.getClass().getSimpleName());
                }
                break;
            }
            
            case INVITE_CHAT: {
                // 요청 형식: 채팅방이름,초대받을사용자ID
                String[] values = message.split(",", -1);
                if (values.length != 2) {
                    writeResponse(socket, "INVITE_CHAT_RESULT:INVALID");
                    break;
                }

                String roomName = values[0];
                String targetId = values[1];
                ChatRoom room = chatService.getChatRoom(roomName);
                User target = chatService.getUser(targetId);

                // 실제 방 참여자만 초대할 수 있다.
                // 1:1 방은 인원을 늘릴 수 없으므로 초대 대상에서 제외한다.
                if (room == null
                        || room.getType() != RoomType.GROUP
                        || !room.getUsers().contains(loggedInUser)
                        || target == null
                        || target == loggedInUser
                        || room.getUsers().contains(target)) {
                    writeResponse(socket, "INVITE_CHAT_RESULT:INVALID");
                    break;
                }

                // 방 이름과 초대한 사람의 닉네임을 안전하게 전송한다.
                String encodedRoom = java.util.Base64.getEncoder()
                        .encodeToString(roomName.getBytes(
                                java.nio.charset.StandardCharsets.UTF_8));
                String encodedInviter = java.util.Base64.getEncoder()
                        .encodeToString(loggedInUser.getName().getBytes(
                                java.nio.charset.StandardCharsets.UTF_8));

                writeResponse(target.getSocket(),
                        "INVITE_CHAT:" + encodedRoom + "," + encodedInviter);
                writeResponse(socket, "INVITE_CHAT_RESULT:SENT");
                break;
            }

            case ENTER_CHAT: {
                synchronized (chatService) {
                    EnterChatRequest request = new EnterChatRequest(message);
                    String roomName = request.getChatRoomName();

                    // 현재 소켓에서 로그인한 사용자와 요청 ID가 일치해야 한다.
                    if (!loggedInUser.getId().equals(request.getUserId())) {
                        break;
                    }

                    ChatRoom room = chatService.getChatRoom(roomName);
                    if (room == null) {
                        break;
                    }

                    if (room.isClosed()) {
                        break;
                    }

                    // 재접속한 1:1 방은 저장된 참여자 ID로 검사한다.
                    if (room.getType() == RoomType.DIRECT
                            && !room.hasMember(loggedInUser.getMemberId())) {
                        break;
                    }

                    // 그룹방 초대 수락 시 참여 기록도 DB에 추가된다.
                    chatService.enterChatRoom(roomName, loggedInUser.getId());

                    // 실시간 입장 알림보다 이전 대화를 먼저 전송한다.
                    sendRecentHistory(roomName);

                    sendMessage(new MessageResponse(
                            MessageType.ENTER,
                            roomName,
                            loggedInUser.getName(),
                            loggedInUser.getEnterString()));

                    sendMessage(new UserListResponse(
                            roomName,
                            chatService.getChatRoomUsers(roomName)));

                    // 새로 참여한 방을 로비 목록에도 반영한다.
                    writeResponse(
                            socket,
                            new ChatRoomListResponse(
                                    visibleRoomsFor(loggedInUser)));
                }
                break;
            }

            case EXIT_CHAT: {
                ExitChatRequest request = new ExitChatRequest(message);

                // 요청자가 실제 로그인 사용자이고, 이 방의 참여자인지 확인한다.
                if (!loggedInUser.getId().equals(request.getUserId())) {
                    writeResponse(socket, "EXIT_CHAT_RESULT:ERROR," + request.getChatRoomName());
                    break;
                }

                ChatRoom room = chatService.getChatRoom(
                        request.getChatRoomName());

                if (room == null
                        || room.isClosed()
                        || !room.hasMember(loggedInUser.getMemberId())
                        || !room.getUsers().contains(loggedInUser)) {
                    writeResponse(socket, "EXIT_CHAT_RESULT:ERROR," + request.getChatRoomName());
                    break;
                }

                String roomName = room.getName();

                try {
                    // ChatService가 DB 참여 기록을 먼저 삭제한다.
                    // 마지막 참여자라면 빈 방도 삭제한다.
                    User exitUser = chatService.exitChatRoom(
                            roomName, loggedInUser.getId());

                    // 요청자에게 DB 처리가 성공했음을 알린다.
                    writeResponse(
                            socket, "EXIT_CHAT_RESULT:SUCCESS," + roomName);

                    if (room.ieExistUser()) {
                        // 방에 남은 접속자에게 퇴장과 사용자 목록을 알린다.
                        sendMessage(new MessageResponse(
                                MessageType.EXIT,
                                roomName,
                                exitUser.getName(),
                                exitUser.getExitString()));

                        sendMessage(new UserListResponse(
                                roomName,
                                new java.util.ArrayList<>(room.getUsers())));
                    }

                    // 각 사용자의 DB 참여 관계에 맞는 방 목록을 다시 보낸다.
                    sendMessage(new ChatRoomListResponse(
                            chatService.getChatRooms()));

                } catch (UserNotFoundException
                        | ChatRoomNotFoundException
                        | IllegalStateException exception) {
                    System.err.println(
                            "채팅방 나가기 실패: "
                            + exception.getClass().getSimpleName());
                 // 여러 방을 동시에 열었을 때 어느 방의 실패인지 구별한다.
                    writeResponse(
                            socket,
                            "EXIT_CHAT_RESULT:ERROR," + request.getChatRoomName());
                }

                break;
            }
        }
    }
    
    private void handleFileStart(String message) {
        if (pendingUpload != null) {
            writeResponse(socket, "FILE_READY:BUSY");
            return;
        }

        try {
            FileUploadSession session =
                    FileUploadSession.fromStartMessage(message);

            synchronized (chatService) {
                ChatRoom room = chatService.getChatRoom(session.roomName());

                // 현재 실제로 입장한 방에만 파일을 보낼 수 있다.
                if (room == null
                        || !room.getUsers().contains(loggedInUser)) {
                    writeResponse(socket, "FILE_READY:DENIED");
                    return;
                }
            }

            pendingUpload = session;
            writeResponse(socket, "FILE_READY:OK");

        } catch (IllegalArgumentException error) {
            writeResponse(socket, "FILE_READY:INVALID");
        }
    }

    private void handleFileChunk(String message) {
        if (pendingUpload == null) {
            writeResponse(socket, "FILE_RESULT:ERROR,NO_UPLOAD");
            return;
        }

        try {
            pendingUpload.appendChunk(message);
        } catch (IllegalArgumentException error) {
            // 잘못된 조각 이후에는 불완전한 파일을 계속 사용하지 않는다.
            pendingUpload = null;
            writeResponse(socket, "FILE_RESULT:ERROR,INVALID_CHUNK");
        }
    }

    private void handleFileEnd(String message) {
        FileUploadSession session = pendingUpload;
        pendingUpload = null;

        if (session == null || !message.isEmpty()) {
            writeResponse(socket, "FILE_RESULT:ERROR,NO_UPLOAD");
            return;
        }

        try {
            byte[] fileData = session.finish();

            synchronized (chatService) {
                ChatRoom room = chatService.getChatRoom(session.roomName());
                if (room == null
                        || !room.getUsers().contains(loggedInUser)) {
                    writeResponse(socket, "FILE_RESULT:ERROR,DENIED");
                    return;
                }
            }

            // DAO가 파일 메시지와 원본을 한 트랜잭션으로 저장한다.
            long attachmentId = chatAttachmentDao.save(
                    session.roomName(),
                    loggedInUser.getMemberId(),
                    session.fileName(),
                    session.mimeType(),
                    fileData);

            writeResponse(socket, "FILE_RESULT:OK," + attachmentId);

            // 파일 바이트 대신 ID와 표시 정보만 같은 방에 알린다.
            String notice = "FILE_NOTICE:"
                    + attachmentId + ","
                    + encodeFileText(session.roomName()) + ","
                    + encodeFileText(session.fileName()) + ","
                    + session.mimeType() + ","
                    + fileData.length + ","
                    + encodeFileText(loggedInUser.getName());

            synchronized (chatService) {
                ChatRoom room = chatService.getChatRoom(session.roomName());
                if (room != null) {
                    for (User roomUser :
                            new java.util.ArrayList<>(room.getUsers())) {
                        writeResponse(roomUser.getSocket(), notice);
                    }
                }
            }

        } catch (IllegalArgumentException | SQLException error) {
            System.err.println("파일 저장 실패: "
                    + error.getClass().getSimpleName());
            writeResponse(socket, "FILE_RESULT:ERROR,SAVE_FAILED");
        }
    }
    
    private void handleFileGet(String message) {
        long attachmentId;

        try {
            attachmentId = Long.parseLong(message);
            if (attachmentId <= 0) {
                throw new NumberFormatException("파일 ID 오류");
            }
        } catch (NumberFormatException error) {
            writeResponse(socket, "FILE_DOWNLOAD_END:0,ERROR,INVALID_ID");
            return;
        }

        try {
            // DAO가 요청자의 채팅방 참여 여부를 DB에서 확인한다.
            Optional<ChatAttachmentDao.StoredAttachment> found =
                    chatAttachmentDao.findById(
                            attachmentId,
                            loggedInUser.getMemberId());

            if (found.isEmpty()) {
                writeResponse(
                        socket,
                        "FILE_DOWNLOAD_END:"
                                + attachmentId + ",ERROR,NOT_FOUND");
                return;
            }

            ChatAttachmentDao.StoredAttachment file = found.get();
            byte[] bytes = file.fileData();

            if (bytes == null
                    || bytes.length != file.fileSizeBytes()
                    || bytes.length > ChatAttachmentDao.MAX_FILE_BYTES) {
                writeResponse(
                        socket,
                        "FILE_DOWNLOAD_END:"
                                + attachmentId + ",ERROR,INVALID_DATA");
                return;
            }

            // 파일 이름은 한글·쉼표를 포함할 수 있어 Base64로 보낸다.
            writeResponse(
                    socket,
                    "FILE_DOWNLOAD_BEGIN:"
                            + attachmentId + ","
                            + encodeFileText(file.fileName()) + ","
                            + file.mimeType() + ","
                            + bytes.length + ","
                            + file.sha256Hex());

            // 업로드 때와 같이 최대 16KB씩 보내 한 줄이 지나치게 길어지지 않게 한다.
            int sequence = 0;
            final int chunkBytes = 16 * 1024;

            for (int offset = 0; offset < bytes.length;
                    offset += chunkBytes) {
                int end = Math.min(offset + chunkBytes, bytes.length);
                byte[] chunk = Arrays.copyOfRange(bytes, offset, end);
                String encoded = java.util.Base64.getEncoder()
                        .encodeToString(chunk);

                writeResponse(
                        socket,
                        "FILE_DOWNLOAD_CHUNK:"
                                + attachmentId + ","
                                + sequence + ","
                                + encoded);
                sequence++;
            }

            writeResponse(
                    socket,
                    "FILE_DOWNLOAD_END:" + attachmentId + ",OK");

        } catch (SQLException error) {
            System.err.println("파일 다운로드 조회 실패: "
                    + error.getClass().getSimpleName());
            writeResponse(
                    socket,
                    "FILE_DOWNLOAD_END:"
                            + attachmentId + ",ERROR,DB_ERROR");
        }
    }

    private String encodeFileText(String value) {
        return java.util.Base64.getEncoder().encodeToString(
                value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    
    private List<ChatRoom> visibleRoomsFor(User viewer) {
        List<ChatRoom> visible = new java.util.ArrayList<>();

        for (ChatRoom room : chatService.getChatRooms()) {
            // 그룹/1:1 모두 저장된 참여자에게만 표시한다.
            // 방에서 나가면 참여자 ID가 삭제되므로 재접속해도 보이지 않는다.
            if (!room.isClosed() && room.hasMember(viewer.getMemberId())) {
                visible.add(room);
            }
        }

        return visible;
    }
    
    private void handleGalleryGet(String message) {
        long messageId = 0;

        try {
            // 요청 형식: Base64(방 이름),메시지 ID
            String[] values = message.split(",", -1);
            if (values.length != 2) {
                throw new IllegalArgumentException("이미지 요청 형식 오류");
            }

            String roomName = new String(
                    java.util.Base64.getDecoder().decode(values[0]),
                    java.nio.charset.StandardCharsets.UTF_8);
            messageId = Long.parseLong(values[1]);

            if (roomName.isBlank() || roomName.length() > 40
                    || messageId <= 0) {
                throw new IllegalArgumentException("이미지 요청 값 오류");
            }

            ChatRoom requestedRoom = chatService.getChatRoom(roomName);
            if (requestedRoom == null || requestedRoom.isClosed()) {
                writeResponse(socket, "GALLERY_IMAGE_END:" + messageId + ",ERROR");
                return;
            }

            // DAO가 이 이미지가 요청한 방에 있는지와
            // 로그인한 사용자의 방 참여 여부를 모두 확인한다.
            Optional<ImageGalleryDao.GalleryImageData> found =
                    imageGalleryDao.findImage(
                            roomName,
                            messageId,
                            loggedInUser.getMemberId());

            if (found.isEmpty()) {
                writeResponse(socket,
                        "GALLERY_IMAGE_END:"
                        + messageId + ",ERROR");
                return;
            }

            ImageGalleryDao.GalleryImageData image = found.get();
            byte[] bytes = image.bytes();

            if (bytes == null || bytes.length == 0
                    || bytes.length > 10 * 1024 * 1024) {
                writeResponse(socket,
                        "GALLERY_IMAGE_END:"
                        + messageId + ",ERROR");
                return;
            }

            // 클라이언트가 수신 후 원본과 같은 데이터인지 검증한다.
            String hash = java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest
                            .getInstance("SHA-256")
                            .digest(bytes));

            // 전송 도중 다른 응답이 끼어들지 않도록 한 묶음으로 보낸다.
            synchronized (socket) {
                writeResponse(socket,
                        "GALLERY_IMAGE_BEGIN:"
                        + messageId + ","
                        + image.mimeType() + ","
                        + bytes.length + ","
                        + hash);

                final int chunkBytes = 16 * 1024;
                int sequence = 0;

                for (int offset = 0;
                        offset < bytes.length;
                        offset += chunkBytes) {

                    int end = Math.min(offset + chunkBytes, bytes.length);
                    byte[] chunk = Arrays.copyOfRange(
                            bytes, offset, end);

                    String encoded = java.util.Base64.getEncoder()
                            .encodeToString(chunk);

                    writeResponse(socket,
                            "GALLERY_IMAGE_CHUNK:"
                            + messageId + ","
                            + sequence + ","
                            + encoded);
                    sequence++;
                }

                writeResponse(socket,
                        "GALLERY_IMAGE_END:"
                        + messageId + ",OK");
            }

        } catch (IllegalArgumentException
                | SQLException
                | GeneralSecurityException exception) {

            System.err.println("갤러리 이미지 전송 실패: "
                    + exception.getClass().getSimpleName());

            writeResponse(socket,
                    "GALLERY_IMAGE_END:"
                    + messageId + ",ERROR");
        }
    }
    
    private void handleGalleryList(String message) {
        String roomName = "";

        try {
            // 요청 형식: GALLERY_LIST:Base64(채팅방 이름)
            // 사용자 ID는 요청에서 받지 않고 로그인한 소켓에서 가져온다.
            roomName = new String(
                    java.util.Base64.getDecoder().decode(message),
                    java.nio.charset.StandardCharsets.UTF_8
            );

            if (roomName.isBlank() || roomName.length() > 40) {
                throw new IllegalArgumentException("채팅방 이름이 올바르지 않습니다.");
            }

            // 다른 채팅방의 이름을 알고 있더라도 참여자가 아니면 조회를 거부한다.
            // DAO에서도 DB의 참여자 정보를 다시 확인한다.
            boolean allowed;
            synchronized (chatService) {
                ChatRoom room = chatService.getChatRoom(roomName);
                allowed = room != null
                        && !room.isClosed()
                        && (ChatDao.LOBBY_CHAT_NAME.equals(roomName)
                            || room.hasMember(loggedInUser.getMemberId()));
            }

            if (!allowed) {
                writeResponse(socket,
                        "GALLERY_END:" + encodeGalleryField(roomName)
                        + ",ERROR,0");
                return;
            }

            List<ImageGalleryDao.GalleryImage> images =
                    imageGalleryDao.findImages(
                            roomName, loggedInUser.getMemberId());

            // 목록 응답이 다른 응답 사이에 섞이지 않게 묶어서 보낸다.
            // 문자열 필드는 쉼표와 줄바꿈에 안전하도록 Base64로 인코딩한다.
            synchronized (socket) {
                for (ImageGalleryDao.GalleryImage item : images) {
                    String attachmentId = item.attachmentId() == null
                            ? "0"  // 그림판 이미지에는 첨부파일 ID가 없다.
                            : Long.toString(item.attachmentId());

                    writeResponse(socket,
                            "GALLERY_ITEM:"
                            + encodeGalleryField(roomName) + ","
                            + item.messageId() + ","
                            + attachmentId + ","
                            + encodeGalleryField(item.senderName()) + ","
                            + encodeGalleryField(item.imageSource()) + ","
                            + encodeGalleryField(item.imageName()) + ","
                            + encodeGalleryField(item.mimeType()) + ","
                            + item.sentAt());
                }

                // 목록이 비어 있어도 OK,0을 보내 조회 완료를 알린다.
                writeResponse(socket,
                        "GALLERY_END:" + encodeGalleryField(roomName)
                        + ",OK," + images.size());
            }

        } catch (IllegalArgumentException | SQLException exception) {
            System.err.println("갤러리 목록 조회 실패: "
                    + exception.getClass().getSimpleName());

            writeResponse(socket,
                    "GALLERY_END:" + encodeGalleryField(roomName)
                    + ",ERROR,0");
        }
    }

    private static String encodeGalleryField(String value) {
        return java.util.Base64.getEncoder().encodeToString(
                value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    
    private void handleReplyMessage(String message) {
        try {
            ReplyMessageRequest request =
                    new ReplyMessageRequest(message);

            synchronized (chatService) {
                ChatRoom room = chatService.getChatRoom(
                        request.getRoomName());

                // DB 참여자 검사에 더해 실제 방에 입장한 사용자만
                // 이 소켓으로 답장을 보낼 수 있게 한다.
                if (room == null
                        || !room.getUsers().contains(loggedInUser)) {
                    writeResponse(socket, "REPLY_RESULT:ERROR");
                    return;
                }

                // 원문이 이 방에 있고 열람 가능한지 먼저 확인한다.
                Optional<ChatReplyDao.ReplyTarget> found =
                        chatReplyDao.findTarget(
                                request.getRoomName(),
                                loggedInUser.getMemberId(),
                                request.getTargetMessageId());

                if (found.isEmpty()) {
                    writeResponse(socket, "REPLY_RESULT:ERROR");
                    return;
                }

                ChatReplyDao.ReplyTarget target = found.get();

                String filteredReply = new ForbiddenWordService().filter(
                        request.getRoomName(), request.getReplyText());
                Set<Integer> mentionedUserIds =
                        mentionService.findTargets(
                                filteredReply,
                                new java.util.ArrayList<>(room.getUsers()));

                // 저장 시점에 같은 방·참여 여부를 DAO가 다시 검사한다.
                // 반환값은 새로 저장된 답장 메시지의 ID다.
                long newMessageId = chatReplyDao.saveReply(
                        request.getRoomName(),
                        loggedInUser.getMemberId(),
                        target.messageId(),
                        filteredReply,
                        mentionedUserIds);

                String encodedRoom =
                        encodeReplyField(request.getRoomName());

                // 요청자에게 먼저 저장 결과와 새 메시지 ID를 보낸다.
                writeResponse(socket,
                        "REPLY_RESULT:OK,"
                        + encodedRoom + ","
                        + newMessageId + ","
                        + target.messageId());

                // 발신자를 포함한 현재 방 사용자 모두에게 답장을 보낸다.
                // 클라이언트는 이 알림으로 화면에 답장을 한 번 표시한다.
                String notice =
                        "REPLY_NOTICE:"
                        + encodedRoom + ","
                        + newMessageId + ","
                        + target.messageId() + ","
                        + encodeReplyField(loggedInUser.getName()) + ","
                        + encodeReplyField(target.senderName()) + ","
                        + encodeReplyField(target.preview()) + ","
                        + encodeReplyField(filteredReply);

                for (User user :
                        new java.util.ArrayList<>(room.getUsers())) {
                    writeResponse(user.getSocket(),
                            notice + ","
                            + (user != loggedInUser
                                && mentionedUserIds.contains(
                                        user.getMemberId())));
                }
            }

        } catch (IllegalArgumentException | SQLException exception) {
            // 요청 내용은 로그에 남기지 않는다.
            System.err.println("답장 처리 실패: "
                    + exception.getClass().getSimpleName());
            writeResponse(socket, "REPLY_RESULT:ERROR");
        }
    }

    private static String encodeReplyField(String value) {
        return java.util.Base64.getEncoder().encodeToString(
                value.getBytes(
                        java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String decodeReplyField(String value) {
        return new String(java.util.Base64.getDecoder().decode(value),
                java.nio.charset.StandardCharsets.UTF_8);
    }

    private void handleChatSearch(String message) {
        String roomName = "";

        try {
            // 방 이름과 검색어를 해석한다.
            // 요청에는 사용자 ID를 넣지 않는다.
            ChatSearchRequest request = new ChatSearchRequest(message);
            roomName = request.getRoomName();

            // 현재 로그인한 사용자가 접근할 수 있는 방인지 확인한다.
            // 로비는 로그인한 사용자에게 열려 있고,
            // 일반 채팅방은 DB에 기록된 참여자만 검색할 수 있다.
            boolean allowed;
            synchronized (chatService) {
                ChatRoom room = chatService.getChatRoom(roomName);
                allowed = room != null
                        && !room.isClosed()
                        && (ChatDao.LOBBY_CHAT_NAME.equals(roomName)
                                || room.hasMember(loggedInUser.getMemberId()));
            }

            if (!allowed) {
                writeResponse(socket,
                        new ChatSearchEndResponse(roomName, false, 0));
                return;
            }

            // 로그인한 소켓의 사용자 ID를 DAO에 전달한다.
            // DAO에서도 방 참여 여부와 귓속말 열람 권한을 다시 검사한다.
            List<ChatSearchDao.SearchResult> results =
                    chatSearchDao.search(
                            roomName,
                            loggedInUser.getMemberId(),
                            request.getKeyword());

            // 결과 여러 건과 완료 응답을 한 묶음으로 전송한다.
            synchronized (socket) {
                for (ChatSearchDao.SearchResult result : results) {
                    writeResponse(socket, new ChatSearchItemResponse(
                            roomName,
                            result.messageId(),
                            result.senderLoginId(),
                            result.senderName(),
                            result.messageType(),
                            result.content(),
                            result.sentAt()));
                }

                // 결과가 0건이어도 OK와 0을 보내 검색 완료를 알린다.
                writeResponse(socket,
                        new ChatSearchEndResponse(
                                roomName, true, results.size()));
            }

        } catch (IllegalArgumentException | SQLException exception) {
            // 검색어와 메시지 내용은 로그에 남기지 않는다.
            System.err.println("채팅 검색 실패: "
                    + exception.getClass().getSimpleName());

            writeResponse(socket,
                    new ChatSearchEndResponse(roomName, false, 0));
        }
    }
    
    private void sendRecentHistory(String roomName) {
        // 응답의 방 이름을 Base64로 인코딩해 구분자와 충돌하지 않게 한다.
        String encodedRoom = java.util.Base64.getEncoder()
                .encodeToString(roomName.getBytes(
                        java.nio.charset.StandardCharsets.UTF_8));

        List<ChatHistoryDao.StoredMessage> history = null;
        try {
            // DAO가 방 참여 여부와 귓속말 조회 권한을 검사한다.
            history = chatHistoryDao.findRecent(
                    roomName, loggedInUser.getMemberId());
        } catch (SQLException exception) {
            System.err.println(
                    "이전 대화 조회 실패: "
                    + exception.getClass().getSimpleName());
        }

        // 한 사용자에게 보내는 기록 묶음이 다른 응답과 섞이지 않게 한다.
        synchronized (socket) {
            writeResponse(socket, "CHAT_HISTORY_BEGIN:" + encodedRoom);

            if (history != null) {
                for (ChatHistoryDao.StoredMessage item : history) {
                    writeResponse(socket, new ChatHistoryItemResponse(
                            roomName,
                            item.messageId(),
                            item.senderLoginId(),
                            item.senderName(),
                            item.recipientUserId(),
                            item.type(),
                            item.content(),
                            item.sentAt(),
                            item.replyToMessageId(),
                            item.originalSenderName(),
                            item.originalPreview(),
                            item.mentionedMe()));
                }
            }

            // 조회 실패와 기록 0건을 구별할 수 있게 상태를 보낸다.
            writeResponse(
                    socket,
                    "CHAT_HISTORY_END:" + encodedRoom + ","
                            + (history == null ? "ERROR" : "OK"));
        }
    }
    
    private void sendEmoticonAssets() {
        try {
            // DB에 등록된 각 PNG/GIF 이미지를 로그인한 사용자에게 보낸다.
            for (EmoticonAssetDao.EmoticonAsset asset
                    : emoticonAssetDao.findAll()) {
                writeResponse(socket, new EmoticonAssetResponse(asset));
            }

            // 이미지가 0개여도 완료 응답을 보내 목록 수신이 끝났음을 알린다.
            writeResponse(socket, "EMOTICON_ASSET_END:OK");

        } catch (SQLException exception) {
            // 이미지 조회 실패가 로그인 자체를 종료하지 않도록 분리한다.
            System.err.println("이모티콘 이미지 조회 실패: "
                    + exception.getClass().getSimpleName());
            writeResponse(socket, "EMOTICON_ASSET_END:ERROR");
        }
    }

    private void writeResponse(Socket target, Object response) {
        synchronized (target) {
            try {
                PrintWriter writer =
                        new PrintWriter(target.getOutputStream(), true);

                writer.println(response);

                if (writer.checkError()) {
                    System.err.println("응답 전송 실패");
                }
            } catch (IOException e) {
                System.err.println("연결이 종료된 사용자에게 전송하지 못했습니다.");
            }
        }
    }

    private void sendMessage(DTO dto) {
        switch (dto.getType()) {
            case LOGIN:
                writeResponse(socket, dto);
                break;

            case MESSAGE: {
                MessageResponse response = (MessageResponse) dto;
                ChatRoom room = chatService.getChatRoom(
                        response.getChatRoomName()
                );

                if (room == null) {
                    break;
                }

                for (User user :
                        new java.util.ArrayList<>(room.getUsers())) {

                    if (user.getSocket() != socket) {
                        writeResponse(user.getSocket(), dto);
                    }
                }
                break;
            }

            case USER_LIST: {
                UserListResponse response = (UserListResponse) dto;

                for (User user :
                        new java.util.ArrayList<>(response.getUsers())) {

                    writeResponse(user.getSocket(), dto);
                }
                break;
            }

            case CREATE_CHAT:
                // 그룹 채팅방 생성 알림에만 사용한다.
                for (Socket target :
                        new java.util.ArrayList<>(Application.sockets)) {
                    writeResponse(target, dto);
                }
                break;

            case CHAT_ROOM_LIST:
                // 각 사용자에게 자신이 볼 수 있는 방 목록만 전송한다.
                for (User viewer :
                        new java.util.ArrayList<>(chatService.getUsers())) {
                    writeResponse(
                            viewer.getSocket(),
                            new ChatRoomListResponse(visibleRoomsFor(viewer)));
                }
                break;
        }
    }
    
    private boolean adminAllowed() throws SQLException {
        return loggedInUser != null
                && new UserDao().isAdmin(loggedInUser.getMemberId());
    }

    private void sendAdminUsers(String requestId) {
        if (!validRequestId(requestId)) return;
        String status = "OK";
        try {
            if (!adminAllowed()) status = "DENIED";
            else for (AdminUserDao.UserRow row : new AdminUserDao().findAll()) {
                writeResponse(socket, DtoType.ADMIN_USER_ITEM + ":"
                        + requestId + "," + row.id() + ","
                        + encodeReplyField(row.loginId()) + ","
                        + encodeReplyField(row.nickname()) + "," + row.role()
                        + "," + row.createdAt() + ","
                        + (row.deletedAt() == null ? "-" : row.deletedAt()));
            }
        } catch (SQLException e) {
            System.err.println("관리자 회원 조회 DB 오류 코드: " + e.getErrorCode());
            status = "ERROR";
        }
        writeResponse(socket, DtoType.ADMIN_USER_END + ":" + requestId
                + "," + status);
    }

    private void changeAdminUser(String request, boolean delete) {
        String[] fields = request.split(",", -1);
        if (fields.length != 2 || !validRequestId(fields[0])) return;
        String status;
        int targetId = -1;
        try {
            targetId = Integer.parseInt(fields[1]);
            if (targetId <= 0 || loggedInUser == null) {
                status = "INVALID";
            } else {
                // 로그인 등록과 삭제·연결 종료를 같은 락으로 직렬화한다.
                synchronized (chatService) {
                    status = new AdminUserDao().change(loggedInUser.getMemberId(),
                            targetId, delete).name();
                    if (delete && "OK".equals(status)) {
                        final int disabledId = targetId;
                        chatService.getUsers().stream()
                                .filter(user -> user.getMemberId() == disabledId)
                                .findFirst().ifPresent(user -> {
                                    writeResponse(user.getSocket(),
                                            DtoType.ADMIN_USER_DISABLED + ":OK");
                                    try {
                                        user.getSocket().close();
                                    } catch (IOException e) {
                                        System.err.println("삭제 회원 연결 종료 실패");
                                    }
                                });
                    }
                }
            }
        } catch (NumberFormatException e) {
            status = "INVALID";
        } catch (SQLException e) {
            System.err.println("관리자 회원 변경 DB 오류 코드: " + e.getErrorCode());
            status = "ERROR";
        }
        writeResponse(socket, DtoType.ADMIN_USER_RESULT + ":"
                + fields[0] + "," + status);
    }

    private void sendAdminWords(String request) {
        String[] fields = request.split(",", -1);
        if (fields.length != 2 || !validRequestId(fields[0])) return;
        String status = "OK";
        try {
            String roomName = decodeReplyField(fields[1]);
            if (roomName.isBlank() || roomName.length() > 100) status = "INVALID";
            else if (!adminAllowed()) status = "DENIED";
            else if (chatService.getChatRoom(roomName) == null) status = "NOT_FOUND";
            else {
                for (String word : new RoomForbiddenWordDao().find(roomName)) {
                    writeResponse(socket, DtoType.ADMIN_WORD_ITEM + ":"
                            + fields[0] + "," + encodeReplyField(word));
                }
            }
        } catch (IllegalArgumentException e) {
            status = "INVALID";
        } catch (SQLException e) {
            System.err.println("금칙어 목록 DB 오류 코드: " + e.getErrorCode());
            status = "ERROR";
        }
        writeResponse(socket, DtoType.ADMIN_WORD_END + ":" + fields[0]
                + "," + status);
    }

    private void changeAdminWord(String request, boolean add) {
        String[] fields = request.split(",", -1);
        if (fields.length != 3 || !validRequestId(fields[0])) return;
        String status = "DENIED";
        try {
            String roomName = decodeReplyField(fields[1]);
            String word = decodeReplyField(fields[2]).trim();
            if (roomName.isBlank() || roomName.length() > 100
                    || word.isBlank() || word.length() > 100
                    || word.indexOf('\n') >= 0 || word.indexOf('\r') >= 0) {
                status = "INVALID";
            } else if (adminAllowed()) {
                RoomForbiddenWordDao dao = new RoomForbiddenWordDao();
                boolean changed = add ? dao.add(roomName, word)
                        : dao.remove(roomName, word);
                status = changed ? "OK" : "NOT_FOUND_OR_EXISTS";
            }
        } catch (IllegalArgumentException e) {
            status = "INVALID";
        } catch (SQLException e) {
            System.err.println("금칙어 변경 DB 오류 코드: " + e.getErrorCode());
            status = "ERROR";
        }
        writeResponse(socket, DtoType.ADMIN_WORD_RESULT + ":" + fields[0]
                + "," + status);
    }

    private void sendAdminMessages(String request) {
        String[] fields = request.split(",", -1);
        if (fields.length != 2 || !validRequestId(fields[0])) return;
        String status = "OK";
        try {
            String roomName = decodeReplyField(fields[1]);
            if (roomName.isBlank() || roomName.length() > 100) {
                status = "INVALID";
            } else if (!adminAllowed()) {
                status = "DENIED";
            } else if (chatService.getChatRoom(roomName) == null) {
                status = "NOT_FOUND";
            } else {
                for (AdminMessageDao.MessageRow row
                        : new AdminMessageDao().findRecent(roomName)) {
                    writeResponse(socket, DtoType.ADMIN_MESSAGE_ITEM + ":"
                            + fields[0] + "," + row.id() + ","
                            + encodeReplyField(row.sender()) + "," + row.type()
                            + "," + encodeReplyField(row.preview()) + ","
                            + row.sentAt());
                }
            }
        } catch (IllegalArgumentException e) {
            status = "INVALID";
        } catch (SQLException e) {
            System.err.println("관리자 메시지 조회 DB 오류 코드: " + e.getErrorCode());
            status = "ERROR";
        }
        writeResponse(socket, DtoType.ADMIN_MESSAGE_END + ":"
                + fields[0] + "," + status);
    }

    private void deleteAdminMessage(String request) {
        String[] fields = request.split(",", -1);
        if (fields.length != 3 || !validRequestId(fields[0])) return;
        String status = "DENIED";
        String roomName = null;
        long messageId = -1;
        try {
            roomName = decodeReplyField(fields[1]);
            messageId = Long.parseLong(fields[2]);
            if (roomName.isBlank() || roomName.length() > 100 || messageId <= 0) {
                status = "INVALID";
            } else if (adminAllowed()) {
                status = new AdminMessageDao().delete(roomName, messageId)
                        ? "OK" : "NOT_FOUND";
            }
        } catch (IllegalArgumentException e) {
            status = "INVALID";
        } catch (SQLException e) {
            System.err.println("관리자 메시지 삭제 DB 오류 코드: " + e.getErrorCode());
            status = "ERROR";
        }
        writeResponse(socket, DtoType.ADMIN_MESSAGE_DELETE_RESULT + ":"
                + fields[0] + "," + status);
        if (!"OK".equals(status)) return;
        ChatRoom room = chatService.getChatRoom(roomName);
        if (room == null) return;
        for (User user : new java.util.ArrayList<>(room.getUsers())) {
            writeResponse(user.getSocket(), DtoType.ADMIN_MESSAGE_DELETED + ":"
                    + encodeReplyField(roomName) + "," + messageId);
        }
    }

    private static boolean validRequestId(String value) {
        try {
            return java.util.UUID.fromString(value).toString().equals(value);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private void sendAdminRooms(String requestId) {
        if (!validRequestId(requestId)) return;
        String status = "OK";
        try {
            if (!adminAllowed()) {
                status = "DENIED";
            } else {
                for (AdminRoomDao.RoomRow row : new AdminRoomDao().findRooms()) {
                    int onlineCount = 0;
                    boolean closed = false;
                    synchronized (chatService) {
                        for (ChatRoom room : chatService.getChatRooms()) {
                            if (room.getRoomId() == row.id()) {
                                onlineCount = room.getUsers().size();
                                closed = room.isClosed();
                                break;
                            }
                        }
                    }
                    writeResponse(socket, DtoType.ADMIN_ROOM_ITEM + ":"
                            + requestId + "," + row.id() + ","
                            + encodeReplyField(row.name()) + ","
                            + row.type() + "," + row.createdAt() + ","
                            + row.memberCount() + "," + onlineCount + ","
                            + closed);
                }
            }
        } catch (SQLException e) {
            System.err.println("관리자 방 조회 DB 오류 코드: " + e.getErrorCode());
            status = "ERROR";
        }
        writeResponse(socket, DtoType.ADMIN_ROOM_END + ":"
                + requestId + "," + status);
    }

    private void sendAdminRoomMembers(String request) {
        String[] values = request.split(",", -1);
        if (values.length != 2 || !validRequestId(values[0])) return;
        String requestId = values[0];
        String status = "OK";
        try {
            long roomId = Long.parseLong(values[1]);
            if (roomId <= 0) {
                status = "INVALID";
            } else if (!adminAllowed()) {
                status = "DENIED";
            } else {
                ChatRoom room = null;
                synchronized (chatService) {
                    for (ChatRoom candidate : chatService.getChatRooms()) {
                        if (candidate.getRoomId() == roomId) {
                            room = candidate;
                            break;
                        }
                    }
                }
                if (room == null) {
                    status = "NOT_FOUND";
                } else {
                    final ChatRoom selectedRoom = room;
                    for (AdminRoomDao.MemberRow member
                            : new AdminRoomDao().findMembers(roomId)) {
                        boolean inRoom;
                        synchronized (chatService) {
                            inRoom = selectedRoom.getUsers().stream().anyMatch(
                                    user -> user.getId().equals(member.loginId()));
                        }
                        writeResponse(socket, DtoType.ADMIN_ROOM_MEMBER_ITEM + ":"
                                + requestId + "," + roomId + ","
                                + encodeReplyField(member.loginId()) + ","
                                + encodeReplyField(member.nickname()) + ","
                                + member.joinedAt() + "," + inRoom);
                    }
                }
            }
        } catch (NumberFormatException e) {
            status = "INVALID";
        } catch (SQLException e) {
            System.err.println("관리자 참여자 조회 DB 오류 코드: " + e.getErrorCode());
            status = "ERROR";
        }
        writeResponse(socket, DtoType.ADMIN_ROOM_MEMBER_END + ":"
                + requestId + "," + status);
    }

    private void closeAdminRoom(String request) {
        String[] values = request.split(",", -1);
        if (values.length != 2 || !validRequestId(values[0])) return;
        String requestId = values[0];
        String status = "DENIED";
        ChatRoom closed = null;
        try {
            long roomId = Long.parseLong(values[1]);
            if (roomId <= 0) {
                status = "INVALID";
            } else if (adminAllowed()) {
                synchronized (chatService) {
                    closed = chatService.forceCloseRoom(roomId);
                }
                status = closed == null ? "NOT_FOUND" : "OK";
            }
        } catch (NumberFormatException e) {
            status = "INVALID";
        } catch (SQLException | IllegalStateException e) {
            System.err.println("채팅방 강제종료 실패: "
                    + e.getClass().getSimpleName());
            status = "ERROR";
        }
        writeResponse(socket, DtoType.ADMIN_ROOM_CLOSE_RESULT + ":"
                + requestId + "," + status);
        if (closed == null) return;

        List<User> onlineUsers;
        synchronized (chatService) {
            onlineUsers = new java.util.ArrayList<>(chatService.getUsers());
        }
        for (User user : onlineUsers) {
            if (closed.hasMember(user.getMemberId())) {
                writeResponse(user.getSocket(), DtoType.ADMIN_ROOM_CLOSED + ":"
                        + encodeReplyField(closed.getName()));
            }
        }
        sendMessage(new ChatRoomListResponse(chatService.getChatRooms()));
    }

    private void reopenAdminRoom(String request) {
        String[] values = request.split(",", -1);
        if (values.length != 2 || !validRequestId(values[0])) return;
        String status = "DENIED";
        try {
            long roomId = Long.parseLong(values[1]);
            if (roomId <= 0) {
                status = "INVALID";
            } else if (adminAllowed()) {
                synchronized (chatService) {
                    status = chatService.reopenRoom(roomId) == null ? "NOT_FOUND" : "OK";
                }
            }
        } catch (NumberFormatException e) {
            status = "INVALID";
        } catch (SQLException | IllegalStateException e) {
            System.err.println("채팅방 재개 실패: " + e.getClass().getSimpleName());
            status = "ERROR";
        }
        writeResponse(socket, DtoType.ADMIN_ROOM_REOPEN_RESULT + ":"
                + values[0] + "," + status);
        if ("OK".equals(status)) {
            sendMessage(new ChatRoomListResponse(chatService.getChatRooms()));
        }
    }

    private void sendPublicProfile(String request) {
        String[] values = request.split(",", -1);
        if (values.length != 2 || request.length() > 128) return;
        String requestId = values[0];
        String targetId;
        try {
            if (!java.util.UUID.fromString(requestId).toString()
                    .equals(requestId)) return;
            targetId = new String(java.util.Base64.getDecoder().decode(values[1]),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return;
        }

        PublicProfileResponse response;
        if (loggedInUser == null) {
            response = new PublicProfileResponse(requestId, "UNAUTHORIZED",
                    null, "NONE", "");
        } else if (!targetId.matches("[A-Za-z0-9_]{4,20}")) {
            response = new PublicProfileResponse(requestId, "INVALID_INPUT",
                    null, "NONE", "");
        } else {
            try {
                var found = new UserDao().findPublicProfileByLoginId(targetId);
                if (found.isEmpty()) {
                    response = new PublicProfileResponse(requestId, "NOT_FOUND",
                            null, "NONE", "");
                } else {
                    var profile = found.get();
                    String image = "";
                    String imageStatus = "NONE";
                    if (profile.imagePath() != null
                            && !profile.imagePath().isBlank()) {
                        try {
                            image = ProfileImageStore.readEncoded(profile.imagePath());
                            imageStatus = "OK";
                        } catch (IOException e) {
                            imageStatus = "MISSING";
                        }
                    }
                    response = new PublicProfileResponse(requestId, "SUCCESS",
                            profile, imageStatus, image);
                }
            } catch (SQLException e) {
                System.err.println("공개 프로필 조회 DB 오류 코드: "
                        + e.getErrorCode());
                response = new PublicProfileResponse(requestId, "ERROR",
                        null, "NONE", "");
            }
        }
        writeResponse(socket, response);
    }

    private void sendProfile(String requestId) throws IOException {
        // 요청에는 회원 번호가 아닌 요청 식별용 UUID만 허용
        try {
            String normalizedId =
                    java.util.UUID.fromString(requestId).toString();

            if (!normalizedId.equals(requestId)) {
                return;
            }
        } catch (IllegalArgumentException e) {
            return;
        }

        ProfileResponse response;

        if (loggedInUser == null) {
            response = new ProfileResponse(
                    requestId,
                    "UNAUTHORIZED",
                    null,
                    "NONE",
                    ""
            );
        } else {
            try {
                // 클라이언트가 지정한 회원이 아닌,
                // 이 연결에서 로그인한 회원의 정보를 조회
                var found = new UserDao()
                        .findProfileById(loggedInUser.getMemberId());

                if (found.isEmpty()) {
                    response = new ProfileResponse(
                            requestId,
                            "NOT_FOUND",
                            null,
                            "NONE",
                            ""
                    );
                } else {
                    var profile = found.get();

                    String image = "";
                    String imageStatus = "NONE";

                    if (profile.imagePath() != null
                            && !profile.imagePath().isBlank()) {
                        try {
                            image = ProfileImageStore.readEncoded(
                                    profile.imagePath()
                            );
                            imageStatus = "OK";
                        } catch (IOException e) {
                            imageStatus = "MISSING";

                            System.err.println(
                                    "프로필 사진 파일을 불러오지 못했습니다."
                            );
                        }
                    }

                    response = new ProfileResponse(
                            requestId,
                            "SUCCESS",
                            profile,
                            imageStatus,
                            image
                    );
                }
            } catch (SQLException e) {
                System.err.println(
                        "프로필 조회 DB 오류 코드: " + e.getErrorCode()
                );

                response = new ProfileResponse(
                        requestId,
                        "ERROR",
                        null,
                        "NONE",
                        ""
                );
            }
        }

        synchronized (socket) {
            PrintWriter writer =
                    new PrintWriter(socket.getOutputStream(), true);

            writer.println(response);

            if (writer.checkError()) {
                throw new IOException("프로필 조회 응답 전송 실패");
            }
        }
    }
    
    private static String decodeProfileValue(String value) {
        return new String(
                java.util.Base64.getDecoder().decode(value),
                java.nio.charset.StandardCharsets.UTF_8
        );
    }

    private void updateProfile(String message) throws IOException {
        String[] values = message.split(",", -1);

        // 요청 UUID 검증
        String requestId = values[0];

        try {
            if (!java.util.UUID.fromString(requestId)
                    .toString().equals(requestId)) {
                return;
            }
        } catch (IllegalArgumentException e) {
            return;
        }

        String status;
        String updatedNickname = null;

        if (loggedInUser == null) {
            status = "UNAUTHORIZED";
        } else if (values.length != 10 || message.length() > 400_000) {
            status = "INVALID_INPUT";
        } else {
            try {
                String nickname = decodeProfileValue(values[1]);
                String statusMessage = decodeProfileValue(values[2]);
                String postalCode = decodeProfileValue(values[3]);
                String address = decodeProfileValue(values[4]);
                String addressDetail = decodeProfileValue(values[5]);

                String imageAction = values[6];
                String imageData = values[7];

                String currentPassword = decodeProfileValue(values[8]);
                String newPassword = decodeProfileValue(values[9]);

                status = new dao.ProfileDao().update(
                        loggedInUser.getMemberId(),
                        nickname,
                        statusMessage,
                        postalCode,
                        address,
                        addressDetail,
                        imageAction,
                        imageData,
                        currentPassword,
                        newPassword
                );

                if ("SUCCESS".equals(status)) {
                    updatedNickname = nickname.trim();

                    synchronized (chatService) {
                        loggedInUser.setName(updatedNickname);
                    }
                }
            } catch (IllegalArgumentException e) {
                status = "INVALID_INPUT";
            } catch (SQLException | GeneralSecurityException
                    | IOException e) {
                // 비밀번호가 포함된 요청 내용은 출력하지 않음
                System.err.println(
                        "프로필 저장 실패: " + e.getClass().getSimpleName()
                );
                status = "ERROR";
            }
        }

        synchronized (socket) {
            PrintWriter writer =
                    new PrintWriter(socket.getOutputStream(), true);

            writer.println(
                    DtoType.PROFILE_UPDATE_RESULT
                    + ":" + requestId + "," + status
            );

            if (writer.checkError()) {
                throw new IOException("프로필 저장 결과 전송 실패");
            }
        }

        if ("SUCCESS".equals(status)) {
            // 로비와 채팅방 사용자 목록의 닉네임 갱신
            sendMessage(new UserListResponse(
                    ChatDao.LOBBY_CHAT_NAME,
                    new java.util.ArrayList<>(chatService.getUsers())
            ));

            for (ChatRoom room :
                    new java.util.ArrayList<>(chatService.getChatRooms())) {

                sendMessage(new UserListResponse(
                        room.getName(),
                        new java.util.ArrayList<>(room.getUsers())
                ));
            }
        }
    }
    
    // 요청 형식은 발송 SEND, 이메일 / 확인 VERIFY, 요청번호, 이메일, 6자리번호, 이메일은 Base64로 전송
    private void handleEmailCode(String message) throws IOException {
        String[] values = message.split(",", -1);

        String action = values.length > 0 ? values[0] : "";
        String requestId = "0";
        String status = "ERROR";

        try {
            service.SignupEmailService emailService =
                    new service.SignupEmailService();

            if ("SEND".equals(action) && values.length == 2) {
                String email = new String(
                        java.util.Base64.getDecoder().decode(values[1]),
                        java.nio.charset.StandardCharsets.UTF_8
                );

                if (!service.SignupEmailService.validEmail(
                        service.SignupEmailService.normalizeEmail(email))) {
                    status = "INVALID_EMAIL";
                } else {
                    long id = emailService.sendSignupCode(email);
                    requestId = Long.toString(id);
                    status = "SENT";
                }

            } else if ("VERIFY".equals(action) && values.length == 4) {
                long id = Long.parseLong(values[1]);
                requestId = Long.toString(id);

                String email = new String(
                        java.util.Base64.getDecoder().decode(values[2]),
                        java.nio.charset.StandardCharsets.UTF_8
                );

                boolean matched = emailService.verifySignupCode(
                        id, email, values[3]
                );

                status = matched ? "VERIFIED" : "INVALID_CODE";
            }
        } catch (IllegalArgumentException e) {
            status = "INVALID_INPUT";
        } catch (Exception e) {
            // 인증번호와 메일 비밀번호는 로그에 남기지 않음
            System.err.println(
                    "이메일 인증 처리 실패: "
                    + e.getClass().getSimpleName()
            );
            status = "ERROR";
        }

        synchronized (socket) {
            PrintWriter writer =
                    new PrintWriter(socket.getOutputStream(), true);

            writer.println(
                    DtoType.EMAIL_CODE_RESULT + ":"
                    + action + "," + requestId + "," + status
            );

            if (writer.checkError()) {
                throw new IOException("이메일 인증 응답 전송 실패");
            }
        }
    }
    
    private void handleAccountRecovery(String message) throws IOException {
        String[] values = message.split(",", -1);
        String action = values.length > 0 ? values[0] : "";
        String status = "ERROR";
        String requestId = "0";
        String encodedLoginId = "";

        try {
            service.AccountRecoveryService recovery =
                    new service.AccountRecoveryService();

            if ("FIND_ID_SEND".equals(action) && values.length == 2) {
                String email = new String(
                        java.util.Base64.getDecoder().decode(values[1]),
                        java.nio.charset.StandardCharsets.UTF_8);

                if (!service.SignupEmailService.validEmail(
                        service.SignupEmailService.normalizeEmail(email))) {
                    status = "INVALID_EMAIL";
                } else {
                    long id = recovery.sendFindIdCode(email);
                    requestId = Long.toString(id);
                    status = "SENT";
                }

            } else if ("FIND_ID_VERIFY".equals(action)
                    && values.length == 4) {
                long id = Long.parseLong(values[1]);
                requestId = Long.toString(id);

                String email = new String(
                        java.util.Base64.getDecoder().decode(values[2]),
                        java.nio.charset.StandardCharsets.UTF_8);

                String loginId = recovery.verifyFindIdCode(
                        id, email, values[3]);

                if (loginId == null) {
                    status = "INVALID_CODE";
                } else if (loginId.isEmpty()) {
                    status = "NO_ACCOUNT";
                } else {
                    status = "VERIFIED";
                    encodedLoginId = java.util.Base64.getEncoder()
                            .encodeToString(loginId.getBytes(
                                    java.nio.charset.StandardCharsets.UTF_8));
                }
            } else if ("RESET_SEND".equals(action)
                    && values.length == 3) {
                String loginId = new String(
                        java.util.Base64.getDecoder().decode(values[1]),
                        java.nio.charset.StandardCharsets.UTF_8);
                String email = new String(
                        java.util.Base64.getDecoder().decode(values[2]),
                        java.nio.charset.StandardCharsets.UTF_8);

                long id = recovery.sendResetCode(loginId, email);
                requestId = Long.toString(id);
                status = "SENT";

            } else if ("RESET_COMMIT".equals(action)
                    && values.length == 6) {
                long id = Long.parseLong(values[1]);
                requestId = Long.toString(id);

                String loginId = new String(
                        java.util.Base64.getDecoder().decode(values[2]),
                        java.nio.charset.StandardCharsets.UTF_8);
                String email = new String(
                        java.util.Base64.getDecoder().decode(values[3]),
                        java.nio.charset.StandardCharsets.UTF_8);
                String newPassword = new String(
                        java.util.Base64.getDecoder().decode(values[5]),
                        java.nio.charset.StandardCharsets.UTF_8);

                status = recovery.resetPassword(
                        id, loginId, email, values[4], newPassword);
            } else {
                status = "INVALID_INPUT";
            }

        } catch (IllegalArgumentException e) {
            status = "INVALID_INPUT";
        } catch (IllegalStateException e) {
            status = "RATE_LIMIT".equals(e.getMessage())
                    ? "WAIT" : "ERROR";
        } catch (Exception e) {
            System.err.println(
                    "아이디 찾기 처리 실패: "
                    + e.getClass().getSimpleName());
            status = "ERROR";
        }

        synchronized (socket) {
            PrintWriter writer =
                    new PrintWriter(socket.getOutputStream(), true);
            writer.println(DtoType.ACCOUNT_RECOVERY_RESULT
                    + ":" + action + "," + status + ","
                    + requestId + "," + encodedLoginId);

            if (writer.checkError()) {
                throw new IOException("아이디 찾기 결과 전송 실패");
            }
        }
    }
    
    private static boolean isValidDrawing(String encoded) {
        // Base64 문자열 자체가 지나치게 크면 디코딩 전에 거부한다.
        if (encoded == null || encoded.length() > 350000) {
            return false;
        }

        try {
            byte[] png = java.util.Base64.getDecoder().decode(encoded);

            // 그림판의 600×350 PNG만 받는다. PNG 최대 크기는 256 KiB다.
            if (png.length < 24 || png.length > 256 * 1024) {
                return false;
            }

            // PNG 파일 시작 부분의 고정된 서명을 확인한다.
            int[] signature = {137, 80, 78, 71, 13, 10, 26, 10};
            for (int i = 0; i < signature.length; i++) {
                if ((png[i] & 0xff) != signature[i]) {
                    return false;
                }
            }

            // PNG 헤더에는 가로·세로 크기가 각각 4바이트로 기록된다.
            int width = ((png[16] & 0xff) << 24)
                    | ((png[17] & 0xff) << 16)
                    | ((png[18] & 0xff) << 8)
                    | (png[19] & 0xff);
            int height = ((png[20] & 0xff) << 24)
                    | ((png[21] & 0xff) << 16)
                    | ((png[22] & 0xff) << 8)
                    | (png[23] & 0xff);

            return width == 600 && height == 350;
        } catch (IllegalArgumentException exception) {
            // Base64 형식이 아니면 그림 메시지로 취급하지 않는다.
            return false;
        }
    }  
}
