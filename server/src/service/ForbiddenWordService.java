package service;

import dao.RoomForbiddenWordDao;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

public class ForbiddenWordService {
    private final RoomForbiddenWordDao dao = new RoomForbiddenWordDao();

    public String filter(String roomName, String text) throws SQLException {
        List<String> words = dao.find(roomName);
        if (words.isEmpty()) return text;
        words.sort(Comparator.comparingInt(String::length).reversed());
        String pattern = words.stream().map(Pattern::quote)
                .reduce((a, b) -> a + "|" + b).orElseThrow();
        return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                .matcher(text).replaceAll(Matcher.quoteReplacement("***"));
    }
}
