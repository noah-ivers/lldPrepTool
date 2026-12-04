import java.util.*;

public class Harness {
    public static void main(String[] args) {
        TestKit.main(args, Harness::register);
    }

    static List<String> tags(String... t) { return Arrays.asList(t); }

    static void register() {
        // ---- core ----
        TestKit.add("core", "upvotes change author reputation (question +5, answer +10)", true, () -> {
            StackOverflow so = new StackOverflow();
            String alice = so.registerUser("alice"), bob = so.registerUser("bob"), carol = so.registerUser("carol");
            String q = so.postQuestion(alice, "How to reverse a list?", "details", tags("java"));
            String a = so.postAnswer(bob, q, "Use Collections.reverse");
            so.vote(bob, q, true);
            so.vote(alice, a, true);
            TestKit.eq(5, so.reputation(alice), "asker reputation");
            TestKit.eq(10, so.reputation(bob), "answerer reputation");
            TestKit.eq(1, so.score(q), "question score");
            so.vote(carol, a, false);
            TestKit.eq(8, so.reputation(bob), "downvote costs -2");
            TestKit.eq(0, so.score(a), "answer score 1-1");
        });
        TestKit.add("core", "accepting an answer gives +15", true, () -> {
            StackOverflow so = new StackOverflow();
            String alice = so.registerUser("alice"), bob = so.registerUser("bob");
            String q = so.postQuestion(alice, "Q", "b", tags("x"));
            String a = so.postAnswer(bob, q, "ans");
            so.acceptAnswer(alice, a);
            TestKit.eq(15, so.reputation(bob), "accept bonus");
            TestKit.eq(a, so.acceptedAnswer(q), "accepted answer id");
        });
        TestKit.add("core", "search by tag and keyword keeps posting order", true, () -> {
            StackOverflow so = new StackOverflow();
            String u = so.registerUser("u");
            String q1 = so.postQuestion(u, "Java streams", "how do they work", tags("Java", "Streams"));
            String q2 = so.postQuestion(u, "Python lists", "slice syntax", tags("python"));
            String q3 = so.postQuestion(u, "More JAVA", "generics question", tags("java"));
            TestKit.eq(Arrays.asList(q1, q3), so.searchByTag("JAVA"), "tag search is case-insensitive");
            TestKit.eq(Arrays.asList(q2), so.searchByKeyword("SLICE"), "keyword in body");
            TestKit.eq(Arrays.asList(q1, q3), so.searchByKeyword("java"), "keyword in title");
            TestKit.eq(Collections.emptyList(), so.searchByTag("rust"), "no matches");
        });
        TestKit.add("core", "comments on questions and answers", false, () -> {
            StackOverflow so = new StackOverflow();
            String u = so.registerUser("u");
            String q = so.postQuestion(u, "Q", "b", tags("t"));
            String a = so.postAnswer(u, q, "ans");
            String c1 = so.comment(u, q, "nice");
            String c2 = so.comment(u, a, "thanks");
            TestKit.check(c1 != null && c2 != null && !c1.equals(c2), "distinct comment ids");
        });
        TestKit.add("core", "moving the accepted answer moves the bonus", false, () -> {
            StackOverflow so = new StackOverflow();
            String alice = so.registerUser("alice"), bob = so.registerUser("bob"), carol = so.registerUser("carol");
            String q = so.postQuestion(alice, "Q", "b", tags("t"));
            String a1 = so.postAnswer(bob, q, "one");
            String a2 = so.postAnswer(carol, q, "two");
            so.acceptAnswer(alice, a1);
            so.acceptAnswer(alice, a2);
            TestKit.eq(0, so.reputation(bob), "bob loses the bonus");
            TestKit.eq(15, so.reputation(carol), "carol gains the bonus");
            TestKit.eq(a2, so.acceptedAnswer(q), "accepted answer");
            so.acceptAnswer(alice, a2);
            TestKit.eq(15, so.reputation(carol), "re-accept is a no-op");
        });

        // ---- edge cases ----
        TestKit.add("edge", "self-vote and double-vote are rejected", false, () -> {
            StackOverflow so = new StackOverflow();
            String alice = so.registerUser("alice"), bob = so.registerUser("bob");
            String q = so.postQuestion(alice, "Q", "b", tags("t"));
            TestKit.throwsEx(IllegalArgumentException.class, "self vote", () -> so.vote(alice, q, true));
            so.vote(bob, q, true);
            TestKit.throwsEx(IllegalStateException.class, "double vote", () -> so.vote(bob, q, true));
            TestKit.throwsEx(IllegalStateException.class, "double vote opposite direction", () -> so.vote(bob, q, false));
            TestKit.eq(1, so.score(q), "score unchanged by rejected votes");
            TestKit.eq(5, so.reputation(alice), "reputation unchanged by rejected votes");
        });
        TestKit.add("edge", "reputation never goes below zero", false, () -> {
            StackOverflow so = new StackOverflow();
            String alice = so.registerUser("alice"), bob = so.registerUser("bob"), carol = so.registerUser("carol");
            String q = so.postQuestion(alice, "Q", "b", tags("t"));
            so.vote(bob, q, false);
            so.vote(carol, q, false);
            TestKit.eq(0, so.reputation(alice), "floored at 0");
            TestKit.eq(-2, so.score(q), "score itself may be negative");
            so.vote(so.registerUser("dave"), q, true);
            TestKit.eq(5, so.reputation(alice), "floor then +5");
        });
        TestKit.add("edge", "only the asker can accept", false, () -> {
            StackOverflow so = new StackOverflow();
            String alice = so.registerUser("alice"), bob = so.registerUser("bob");
            String q = so.postQuestion(alice, "Q", "b", tags("t"));
            String a = so.postAnswer(bob, q, "ans");
            TestKit.throwsEx(IllegalStateException.class, "non-asker accept", () -> so.acceptAnswer(bob, a));
            TestKit.check(so.acceptedAnswer(q) == null, "nothing accepted");
            TestKit.eq(0, so.reputation(bob), "no bonus");
        });
        TestKit.add("edge", "asker accepting own answer earns no bonus", false, () -> {
            StackOverflow so = new StackOverflow();
            String alice = so.registerUser("alice");
            String q = so.postQuestion(alice, "Q", "b", tags("t"));
            String a = so.postAnswer(alice, q, "self answer");
            so.acceptAnswer(alice, a);
            TestKit.eq(0, so.reputation(alice), "no self bonus");
            TestKit.eq(a, so.acceptedAnswer(q), "still accepted");
        });
        TestKit.add("edge", "validation of inputs", false, () -> {
            StackOverflow so = new StackOverflow();
            String u = so.registerUser("u");
            TestKit.throwsEx(IllegalArgumentException.class, "unknown user", () -> so.postQuestion("ghost", "t", "b", tags("x")));
            TestKit.throwsEx(IllegalArgumentException.class, "blank title", () -> so.postQuestion(u, " ", "b", tags("x")));
            TestKit.throwsEx(IllegalArgumentException.class, "no tags", () -> so.postQuestion(u, "t", "b", tags()));
            TestKit.throwsEx(IllegalArgumentException.class, "too many tags", () -> so.postQuestion(u, "t", "b", tags("1", "2", "3", "4", "5", "6")));
            TestKit.throwsEx(IllegalArgumentException.class, "answer to unknown question", () -> so.postAnswer(u, "nope", "x"));
            String q = so.postQuestion(u, "t", "b", tags("x"));
            TestKit.throwsEx(IllegalArgumentException.class, "blank answer", () -> so.postAnswer(u, q, ""));
            TestKit.throwsEx(IllegalArgumentException.class, "vote on unknown post", () -> so.vote(u, "nope", true));
            TestKit.throwsEx(IllegalArgumentException.class, "score of unknown post", () -> so.score("nope"));
        });
        TestKit.add("edge", "comments are not votable and cannot be commented on", false, () -> {
            StackOverflow so = new StackOverflow();
            String a = so.registerUser("a"), b = so.registerUser("b");
            String q = so.postQuestion(a, "Q", "b", tags("t"));
            String c = so.comment(a, q, "hi");
            TestKit.throwsEx(IllegalArgumentException.class, "vote on comment", () -> so.vote(b, c, true));
            TestKit.throwsEx(IllegalArgumentException.class, "comment on comment", () -> so.comment(b, c, "reply"));
            TestKit.throwsEx(IllegalArgumentException.class, "answer on an answer id", () -> so.postAnswer(a, so.postAnswer(b, q, "x"), "y"));
        });
        TestKit.add("edge", "answer from another question cannot be accepted via wrong asker", false, () -> {
            StackOverflow so = new StackOverflow();
            String alice = so.registerUser("alice"), bob = so.registerUser("bob");
            String q1 = so.postQuestion(alice, "Q1", "b", tags("t"));
            String q2 = so.postQuestion(bob, "Q2", "b", tags("t"));
            String a1 = so.postAnswer(bob, q1, "for q1");
            TestKit.throwsEx(IllegalStateException.class, "bob owns q2, not q1", () -> so.acceptAnswer(bob, a1));
            TestKit.check(so.acceptedAnswer(q2) == null, "q2 unaffected");
        });
        TestKit.add("edge", "empty search query returns nothing", false, () -> {
            StackOverflow so = new StackOverflow();
            String u = so.registerUser("u");
            so.postQuestion(u, "Q", "b", tags("t"));
            TestKit.eq(Collections.emptyList(), so.searchByKeyword(""), "empty keyword");
            TestKit.eq(Collections.emptyList(), so.searchByTag(null), "null tag");
        });

        // ---- concurrency ----
        TestKit.add("concurrency", "concurrent votes are all counted", false, () -> {
            StackOverflow so = new StackOverflow();
            String author = so.registerUser("author");
            String q = so.postQuestion(author, "Q", "b", tags("t"));
            String a = so.postAnswer(author, q, "ans");
            String[] voters = new String[100];
            for (int i = 0; i < voters.length; i++) voters[i] = so.registerUser("v" + i);
            TestKit.parallel(100, i -> so.vote(voters[i], a, true));
            TestKit.eq(100, so.score(a), "score");
            TestKit.eq(1000, so.reputation(author), "reputation");
        });
        TestKit.add("concurrency", "same user racing to vote twice only counts once", false, () -> {
            StackOverflow so = new StackOverflow();
            String author = so.registerUser("author"), voter = so.registerUser("voter");
            String q = so.postQuestion(author, "Q", "b", tags("t"));
            java.util.concurrent.atomic.AtomicInteger accepted = new java.util.concurrent.atomic.AtomicInteger();
            TestKit.parallel(32, i -> {
                try { so.vote(voter, q, true); accepted.incrementAndGet(); } catch (IllegalStateException expected) { }
            });
            TestKit.eq(1, accepted.get(), "exactly one vote wins");
            TestKit.eq(1, so.score(q), "score");
        });
        TestKit.add("concurrency", "concurrent posting yields unique ids and complete search results", false, () -> {
            StackOverflow so = new StackOverflow();
            String u = so.registerUser("u");
            Set<String> ids = Collections.synchronizedSet(new HashSet<>());
            TestKit.parallel(50, i -> {
                for (int n = 0; n < 20; n++) ids.add(so.postQuestion(u, "title " + i + "-" + n, "body", tags("load")));
            });
            TestKit.eq(1000, ids.size(), "unique question ids");
            TestKit.eq(1000, so.searchByTag("load").size(), "all questions findable");
        });
    }
}
