import java.util.*;
import java.util.stream.Collectors;

// Reference design: Post hierarchy (Question/Answer/Comment), pluggable search strategies,
// reputation changes isolated in a ReputationPolicy, one service-level lock.

class User {
    final String id;
    final String name;
    private int reputation;

    User(String id, String name) { this.id = id; this.name = name; }

    int reputation() { return reputation; }
    void adjustReputation(int delta) { reputation = Math.max(0, reputation + delta); }
}

abstract class Post {
    final String id;
    final User author;
    final String body;
    final List<Comment> comments = new ArrayList<>();

    Post(String id, User author, String body) { this.id = id; this.author = author; this.body = body; }
}

class Comment extends Post {
    Comment(String id, User author, String body) { super(id, author, body); }
}

abstract class VotablePost extends Post {
    private final Map<String, Boolean> votes = new HashMap<>();

    VotablePost(String id, User author, String body) { super(id, author, body); }

    boolean hasVoted(String userId) { return votes.containsKey(userId); }
    void recordVote(String userId, boolean up) { votes.put(userId, up); }
    int score() {
        int s = 0;
        for (boolean up : votes.values()) s += up ? 1 : -1;
        return s;
    }
    abstract int upvoteReputation();
}

class Question extends VotablePost {
    final String title;
    final Set<String> tags;
    Answer accepted;

    Question(String id, User author, String title, String body, Set<String> tags) {
        super(id, author, body);
        this.title = title;
        this.tags = tags;
    }

    @Override int upvoteReputation() { return 5; }
}

class Answer extends VotablePost {
    final Question question;

    Answer(String id, User author, Question question, String body) {
        super(id, author, body);
        this.question = question;
    }

    @Override int upvoteReputation() { return 10; }
}

interface SearchStrategy {
    boolean matches(Question q, String query);
}

class TagSearch implements SearchStrategy {
    public boolean matches(Question q, String query) { return q.tags.contains(query.toLowerCase()); }
}

class KeywordSearch implements SearchStrategy {
    public boolean matches(Question q, String query) {
        String k = query.toLowerCase();
        return q.title.toLowerCase().contains(k) || q.body.toLowerCase().contains(k);
    }
}

final class ReputationPolicy {
    static final int DOWNVOTE = -2;
    static final int ACCEPTED = 15;
}

class StackOverflow {
    private final Map<String, User> users = new HashMap<>();
    private final Map<String, Post> posts = new HashMap<>();
    private final List<Question> questions = new ArrayList<>();
    private long seq = 1;

    private String nextId(String prefix) { return prefix + (seq++); }

    private User user(String id) {
        User u = id == null ? null : users.get(id);
        if (u == null) throw new IllegalArgumentException("unknown user: " + id);
        return u;
    }

    private Post post(String id) {
        Post p = id == null ? null : posts.get(id);
        if (p == null) throw new IllegalArgumentException("unknown post: " + id);
        return p;
    }

    private static void requireText(String s, String what) {
        if (s == null || s.isBlank()) throw new IllegalArgumentException(what + " required");
    }

    public synchronized String registerUser(String name) {
        requireText(name, "name");
        User u = new User(nextId("u"), name);
        users.put(u.id, u);
        return u.id;
    }

    public synchronized String postQuestion(String userId, String title, String body, List<String> tags) {
        User u = user(userId);
        requireText(title, "title");
        if (tags == null || tags.isEmpty() || tags.size() > 5) throw new IllegalArgumentException("1..5 tags required");
        Set<String> normalized = new LinkedHashSet<>();
        for (String t : tags) {
            requireText(t, "tag");
            normalized.add(t.trim().toLowerCase());
        }
        Question q = new Question(nextId("q"), u, title, body == null ? "" : body, normalized);
        posts.put(q.id, q);
        questions.add(q);
        return q.id;
    }

    public synchronized String postAnswer(String userId, String questionId, String body) {
        User u = user(userId);
        Post p = post(questionId);
        if (!(p instanceof Question)) throw new IllegalArgumentException("not a question: " + questionId);
        requireText(body, "body");
        Answer a = new Answer(nextId("a"), u, (Question) p, body);
        posts.put(a.id, a);
        return a.id;
    }

    public synchronized String comment(String userId, String postId, String text) {
        User u = user(userId);
        Post p = post(postId);
        if (p instanceof Comment) throw new IllegalArgumentException("cannot comment on a comment");
        requireText(text, "text");
        Comment c = new Comment(nextId("c"), u, text);
        p.comments.add(c);
        posts.put(c.id, c);
        return c.id;
    }

    public synchronized void vote(String userId, String postId, boolean up) {
        User voter = user(userId);
        Post p = post(postId);
        if (!(p instanceof VotablePost)) throw new IllegalArgumentException("post is not votable: " + postId);
        VotablePost vp = (VotablePost) p;
        if (vp.author == voter) throw new IllegalArgumentException("cannot vote on your own post");
        if (vp.hasVoted(userId)) throw new IllegalStateException("already voted");
        vp.recordVote(userId, up);
        vp.author.adjustReputation(up ? vp.upvoteReputation() : ReputationPolicy.DOWNVOTE);
    }

    public synchronized void acceptAnswer(String userId, String answerId) {
        User u = user(userId);
        Post p = post(answerId);
        if (!(p instanceof Answer)) throw new IllegalArgumentException("not an answer: " + answerId);
        Answer a = (Answer) p;
        Question q = a.question;
        if (q.author != u) throw new IllegalStateException("only the asker can accept an answer");
        if (q.accepted == a) return;
        if (q.accepted != null && q.accepted.author != q.author) q.accepted.author.adjustReputation(-ReputationPolicy.ACCEPTED);
        q.accepted = a;
        if (a.author != q.author) a.author.adjustReputation(ReputationPolicy.ACCEPTED);
    }

    public synchronized String acceptedAnswer(String questionId) {
        Post p = post(questionId);
        if (!(p instanceof Question)) throw new IllegalArgumentException("not a question: " + questionId);
        Answer a = ((Question) p).accepted;
        return a == null ? null : a.id;
    }

    public synchronized int reputation(String userId) { return user(userId).reputation(); }

    public synchronized int score(String postId) {
        Post p = post(postId);
        if (!(p instanceof VotablePost)) throw new IllegalArgumentException("post is not votable: " + postId);
        return ((VotablePost) p).score();
    }

    public synchronized List<String> searchByTag(String tag) { return search(new TagSearch(), tag); }

    public synchronized List<String> searchByKeyword(String keyword) { return search(new KeywordSearch(), keyword); }

    private List<String> search(SearchStrategy strategy, String query) {
        if (query == null || query.isBlank()) return Collections.emptyList();
        return questions.stream().filter(q -> strategy.matches(q, query.trim())).map(q -> q.id).collect(Collectors.toList());
    }
}
