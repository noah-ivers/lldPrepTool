import java.util.*;

/*
 * STACK OVERFLOW
 * --------------
 * The hidden tests call ONLY the public API of `StackOverflow` below - keep those
 * signatures. Add any other top-level package-private classes/interfaces/enums to
 * this file to model the domain however you like.
 *
 * Contract
 *  - All ids are Strings you generate. Unknown user/post id -> IllegalArgumentException.
 *  - postQuestion: title must be non-blank, 1..5 tags (case-insensitive, store lower-case),
 *    otherwise IllegalArgumentException.
 *  - postAnswer / comment: body must be non-blank. Comments can be attached to a question or an answer.
 *  - vote(userId, postId, up): only questions and answers are votable (a comment id -> IllegalArgumentException).
 *    Voting on your own post -> IllegalArgumentException. A user may vote once per post;
 *    voting again -> IllegalStateException.
 *  - score(postId) = upvotes - downvotes.
 *  - Reputation of the post's AUTHOR changes: question upvote +5, answer upvote +10, any downvote -2.
 *    Reputation never drops below 0.
 *  - acceptAnswer(userId, answerId): only the asker may accept (otherwise IllegalStateException).
 *    One accepted answer per question; accepting a different one moves the +15 bonus from the old
 *    answer's author to the new one's (no bonus when the answerer is the asker). Re-accepting the
 *    same answer is a no-op.
 *  - searchByTag / searchByKeyword return QUESTION ids in the order they were posted.
 *    Keyword matches title or body, case-insensitively. Tag matching is case-insensitive.
 *  - Must be thread-safe.
 */
class StackOverflow {

    public String registerUser(String name) {
        throw new UnsupportedOperationException("TODO");
    }

    public String postQuestion(String userId, String title, String body, List<String> tags) {
        throw new UnsupportedOperationException("TODO");
    }

    public String postAnswer(String userId, String questionId, String body) {
        throw new UnsupportedOperationException("TODO");
    }

    public String comment(String userId, String postId, String text) {
        throw new UnsupportedOperationException("TODO");
    }

    public void vote(String userId, String postId, boolean up) {
        throw new UnsupportedOperationException("TODO");
    }

    public void acceptAnswer(String userId, String answerId) {
        throw new UnsupportedOperationException("TODO");
    }

    public String acceptedAnswer(String questionId) {
        throw new UnsupportedOperationException("TODO");
    }

    public int reputation(String userId) {
        throw new UnsupportedOperationException("TODO");
    }

    public int score(String postId) {
        throw new UnsupportedOperationException("TODO");
    }

    public List<String> searchByTag(String tag) {
        throw new UnsupportedOperationException("TODO");
    }

    public List<String> searchByKeyword(String keyword) {
        throw new UnsupportedOperationException("TODO");
    }
}
