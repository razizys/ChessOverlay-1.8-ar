package com.anan.chessoverlay;

import java.util.ArrayDeque;
import java.util.Deque;

public class BoardState {
    // Indeks 0 = a8, 63 = h1 (standar FEN)
    private final char[] board = new char[64];
    private boolean whiteToMove = true;
    private boolean boardFlipped = false; // true jika Hitam di bawah
    private final Deque<String> history = new ArrayDeque<>();

    public BoardState() {
        resetStandard();
    }

    public void resetStandard() {
        String start =
                "rnbqkbnr" +
                "pppppppp" +
                "........" +
                "........" +
                "........" +
                "........" +
                "PPPPPPPP" +
                "RNBQKBNR";
        for (int i = 0; i < 64; i++) {
            board[i] = start.charAt(i);
        }
        whiteToMove = true;
        history.clear();
    }

    public char[] copyBoard() {
        char[] copy = new char[64];
        System.arraycopy(board, 0, copy, 0, 64);
        return copy;
    }

    public boolean isWhiteToMove() {
        return whiteToMove;
    }

    public void setWhiteToMove(boolean whiteToMove) {
        this.whiteToMove = whiteToMove;
    }

    public boolean isBoardFlipped() {
        return boardFlipped;
    }

    public void toggleFlip() {
        boardFlipped = !boardFlipped;
    }

    public void setBoardFlipped(boolean boardFlipped) {
        this.boardFlipped = boardFlipped;
    }

    /** Sinkronkan cermin papan dari FEN ChessGame (sumber kebenaran legalitas). */
    public boolean loadFen(String fen) {
        if (fen == null) return false;
        String[] parts = fen.trim().split("\\s+");
        if (parts.length == 0) return false;
        char[] next = new char[64];
        java.util.Arrays.fill(next, '.');
        String[] ranks = parts[0].split("/");
        if (ranks.length != 8) return false;
        for (int r = 0; r < 8; r++) {
            int c = 0;
            for (int i = 0; i < ranks[r].length() && c < 8; i++) {
                char ch = ranks[r].charAt(i);
                if (Character.isDigit(ch)) c += ch - '0';
                else next[r * 8 + c++] = ch;
            }
            if (c != 8) return false;
        }
        System.arraycopy(next, 0, board, 0, 64);
        whiteToMove = parts.length < 2 || !"b".equals(parts[1]);
        return true;
    }

    public String getLastMoveUci() {
        String snap = history.peekLast();
        if (snap == null) return null;
        String[] parts = snap.split("\\|");
        return parts.length >= 3 ? parts[2] : null;
    }

    /**
     * Terapkan langkah UCI (contoh: "e2e4").
     * Mengembalikan true jika koordinat valid dan ada bidak yang berpindah.
     */
    public boolean applyUciMove(String uci) {
        if (uci == null || uci.length() < 4) return false;
        int from = algebraToIndex(uci.substring(0, 2));
        int to = algebraToIndex(uci.substring(2, 4));
        if (from < 0 || to < 0 || from == to) return false;

        char piece = board[from];
        if (piece == '.') return false;

        String snapshot = new String(board) + "|" + (whiteToMove ? "w" : "b") + "|" + uci;
        history.addLast(snapshot);

        // En passant: pion pindah diagonal ke petak kosong.
        if ((piece == 'P' || piece == 'p') && board[to] == '.'
                && (from % 8) != (to % 8)) {
            board[(from / 8) * 8 + (to % 8)] = '.';
        }
        board[to] = (uci.length() >= 5) ? promotePiece(piece, uci.charAt(4)) : piece;
        board[from] = '.';
        // Rokade: geser benteng mengikuti raja.
        if ((piece == 'K' || piece == 'k') && Math.abs((to % 8) - (from % 8)) == 2) {
            int row = from / 8;
            if ((to % 8) == 6) { board[row * 8 + 5] = board[row * 8 + 7]; board[row * 8 + 7] = '.'; }
            if ((to % 8) == 2) { board[row * 8 + 3] = board[row * 8]; board[row * 8] = '.'; }
        }
        whiteToMove = !whiteToMove;
        return true;
    }

    public boolean undo() {
        String snap = history.pollLast();
        if (snap == null) return false;
        String[] parts = snap.split("\\|");
        if (parts.length < 2 || parts[0].length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            board[i] = parts[0].charAt(i);
        }
        whiteToMove = "w".equals(parts[1]);
        return true;
    }

    /**
     * Deteksi langkah dari perubahan 2 petak yang paling kontras saat scan frame overlay.
     */
    public String detectMoveFromDiff(int[] changedIndices) {
        if (changedIndices == null || changedIndices.length < 2) return null;
        int from = -1;
        int to = -1;
        for (int idx : changedIndices) {
            if (idx < 0 || idx >= 64) continue;
            char p = board[idx];
            boolean ownPiece = p != '.' && Character.isUpperCase(p) == whiteToMove;
            if (ownPiece) {
                from = idx;
            } else if (to < 0) {
                // Petak kosong (langkah biasa) atau bidak lawan (capture).
                to = idx;
            }
        }
        if (from >= 0 && to >= 0 && from != to) {
            return indexToAlgebra(from) + indexToAlgebra(to);
        }
        return null;
    }

    public String toFen() {
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < 8; r++) {
            int empty = 0;
            for (int c = 0; c < 8; c++) {
                char p = board[r * 8 + c];
                if (p == '.') {
                    empty++;
                } else {
                    if (empty > 0) {
                        sb.append(empty);
                        empty = 0;
                    }
                    sb.append(p);
                }
            }
            if (empty > 0) sb.append(empty);
            if (r < 7) sb.append('/');
        }
        sb.append(' ').append(whiteToMove ? 'w' : 'b').append(" - - 0 1");
        return sb.toString();
    }

    private char promotePiece(char piece, char promo) {
        boolean isWhite = Character.isUpperCase(piece);
        char lower = Character.toLowerCase(promo);
        return isWhite ? Character.toUpperCase(lower) : lower;
    }

    public static int algebraToIndex(String sq) {
        int col = sq.charAt(0) - 'a';
        int rank = sq.charAt(1) - '1';
        if (col < 0 || col > 7 || rank < 0 || rank > 7) return -1;
        int row = 7 - rank;
        return row * 8 + col;
    }

    public static String indexToAlgebra(int idx) {
        int row = idx / 8;
        int col = idx % 8;
        char file = (char) ('a' + col);
        char rank = (char) ('1' + (7 - row));
        return "" + file + rank;
    }
}
