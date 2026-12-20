package com.anan.chessoverlay;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Representasi papan catur + generator langkah legal murni Java.
 * Koordinat internal: rank 0 = baris 1 (Putih), rank 7 = baris 8 (Hitam);
 * file 0 = kolom a, file 7 = kolom h.
 */
public class ChessGame {
    public static final String START_FEN =
            "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1";

    public static final class Move {
        public final int fromFile;
        public final int fromRank;
        public final int toFile;
        public final int toRank;
        public final char promotion; // 0 jika tidak promosi

        public Move(int ff, int fr, int tf, int tr, char promo) {
            this.fromFile = ff;
            this.fromRank = fr;
            this.toFile = tf;
            this.toRank = tr;
            this.promotion = promo;
        }

        public String toUci() {
            String base = "" + (char) ('a' + fromFile) + (char) ('1' + fromRank)
                    + (char) ('a' + toFile) + (char) ('1' + toRank);
            return promotion == 0 ? base : base + Character.toLowerCase(promotion);
        }
    }

    private final char[][] board = new char[8][8]; // [rank][file]
    private char sideToMove = 'w';
    private boolean wK = true, wQ = true, bK = true, bQ = true;
    private int epFile = -1, epRank = -1;
    private int halfMoveClock = 0;
    private int fullMoveNumber = 1;
    private final Deque<String> history = new ArrayDeque<>();

    public ChessGame() {
        loadFen(START_FEN);
    }

    public ChessGame copy() {
        ChessGame g = new ChessGame();
        g.loadFen(this.toFen());
        return g;
    }

    public synchronized void reset() {
        history.clear();
        loadFen(START_FEN);
    }

    public synchronized char getPiece(int file, int rank) {
        if (file < 0 || file > 7 || rank < 0 || rank > 7) return 0;
        return board[rank][file];
    }

    public synchronized char getSideToMove() {
        return sideToMove;
    }

    public synchronized void setSideToMove(char side) {
        if (side == 'w' || side == 'b') {
            this.sideToMove = side;
        }
    }

    public synchronized boolean canUndo() {
        return !history.isEmpty();
    }

    public synchronized boolean undo() {
        if (history.isEmpty()) return false;
        String prev = history.pop();
        loadFenInternal(prev);
        return true;
    }

    public synchronized void loadFen(String fen) throws IllegalArgumentException {
        loadFenInternal(fen);
        history.clear();
    }

    private void loadFenInternal(String fen) {
        if (fen == null) throw new IllegalArgumentException("FEN kosong");
        String trimmed = fen.trim();
        if (trimmed.isEmpty()) throw new IllegalArgumentException("FEN kosong");
        String[] parts = trimmed.split("\\s+");
        if (parts.length < 2) throw new IllegalArgumentException("FEN tidak lengkap");

        String[] rows = parts[0].split("/");
        if (rows.length != 8) throw new IllegalArgumentException("FEN harus punya 8 baris");

        char[][] next = new char[8][8];
        int whiteKings = 0;
        int blackKings = 0;

        for (int rIdx = 0; rIdx < 8; rIdx++) {
            int rank = 7 - rIdx;
            int file = 0;
            String row = rows[rIdx];
            for (int i = 0; i < row.length(); i++) {
                char c = row.charAt(i);
                if (c >= '1' && c <= '8') {
                    file += (c - '0');
                } else if ("PNBRQKpnbrqk".indexOf(c) >= 0) {
                    if (file >= 8) throw new IllegalArgumentException("Baris FEN terlalu panjang");
                    next[rank][file] = c;
                    if (c == 'K') whiteKings++;
                    if (c == 'k') blackKings++;
                    file++;
                } else {
                    throw new IllegalArgumentException("Karakter FEN tidak dikenal: " + c);
                }
            }
            if (file != 8) throw new IllegalArgumentException("Setiap baris FEN harus berjumlah 8 petak");
        }
        if (whiteKings != 1 || blackKings != 1) {
            throw new IllegalArgumentException("Posisi harus punya tepat satu Raja Putih dan satu Raja Hitam");
        }

        String side = parts[1];
        if (!side.equals("w") && !side.equals("b")) {
            throw new IllegalArgumentException("Giliran jalan harus w atau b");
        }

        boolean nWK = false, nWQ = false, nBK = false, nBQ = false;
        if (parts.length >= 3 && !parts[2].equals("-")) {
            for (int i = 0; i < parts[2].length(); i++) {
                char c = parts[2].charAt(i);
                if (c == 'K') nWK = true;
                else if (c == 'Q') nWQ = true;
                else if (c == 'k') nBK = true;
                else if (c == 'q') nBQ = true;
                else throw new IllegalArgumentException("Hak rokade tidak valid: " + parts[2]);
            }
        }

        int nEpF = -1, nEpR = -1;
        if (parts.length >= 4 && !parts[3].equals("-") && parts[3].length() == 2) {
            char ef = parts[3].charAt(0);
            char er = parts[3].charAt(1);
            if (ef >= 'a' && ef <= 'h' && er >= '1' && er <= '8') {
                nEpF = ef - 'a';
                nEpR = er - '1';
            }
        }

        int nHalf = 0;
        int nFull = 1;
        if (parts.length >= 5) {
            try { nHalf = Math.max(0, Integer.parseInt(parts[4])); } catch (NumberFormatException ignored) {}
        }
        if (parts.length >= 6) {
            try { nFull = Math.max(1, Integer.parseInt(parts[5])); } catch (NumberFormatException ignored) {}
        }

        for (int r = 0; r < 8; r++) {
            System.arraycopy(next[r], 0, board[r], 0, 8);
        }
        sideToMove = side.charAt(0);
        wK = nWK; wQ = nWQ; bK = nBK; bQ = nBQ;
        epFile = nEpF; epRank = nEpR;
        halfMoveClock = nHalf;
        fullMoveNumber = nFull;
    }

    public synchronized String toFen() {
        StringBuilder sb = new StringBuilder();
        for (int rank = 7; rank >= 0; rank--) {
            int empty = 0;
            for (int file = 0; file < 8; file++) {
                char p = board[rank][file];
                if (p == 0) {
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
            if (rank > 0) sb.append('/');
        }
        sb.append(' ').append(sideToMove).append(' ');
        StringBuilder cast = new StringBuilder();
        if (wK) cast.append('K');
        if (wQ) cast.append('Q');
        if (bK) cast.append('k');
        if (bQ) cast.append('q');
        sb.append(cast.length() == 0 ? "-" : cast.toString());
        sb.append(' ');
        if (epFile >= 0 && epRank >= 0) {
            sb.append((char) ('a' + epFile)).append((char) ('1' + epRank));
        } else {
            sb.append('-');
        }
        sb.append(' ').append(halfMoveClock).append(' ').append(fullMoveNumber);
        return sb.toString();
    }

    public static boolean isWhite(char p) {
        return p >= 'A' && p <= 'Z';
    }

    public static boolean isBlack(char p) {
        return p >= 'a' && p <= 'z';
    }

    private static boolean belongsTo(char p, char side) {
        return side == 'w' ? isWhite(p) : isBlack(p);
    }

    public synchronized boolean makeMoveUci(String uci) {
        if (uci == null || uci.length() < 4) return false;
        int ff = uci.charAt(0) - 'a';
        int fr = uci.charAt(1) - '1';
        int tf = uci.charAt(2) - 'a';
        int tr = uci.charAt(3) - '1';
        char promo = uci.length() >= 5 ? Character.toLowerCase(uci.charAt(4)) : 0;
        List<Move> legal = generateLegalMoves();
        for (Move m : legal) {
            if (m.fromFile == ff && m.fromRank == fr && m.toFile == tf && m.toRank == tr) {
                if (m.promotion == 0 || promo == 0 || m.promotion == promo) {
                    Move chosen = (m.promotion != 0 && promo == 0)
                            ? new Move(ff, fr, tf, tr, 'q') : m;
                    return applyMove(chosen, true);
                }
            }
        }
        return false;
    }

    public synchronized boolean applyMove(Move m, boolean recordHistory) {
        if (recordHistory) {
            history.push(toFen());
        }
        char p = board[m.fromRank][m.fromFile];
        char captured = board[m.toRank][m.toFile];
        boolean isPawn = Character.toLowerCase(p) == 'p';
        boolean isKing = Character.toLowerCase(p) == 'k';

        board[m.fromRank][m.fromFile] = 0;

        // En passant capture
        if (isPawn && m.toFile == epFile && m.toRank == epRank && captured == 0) {
            board[m.fromRank][m.toFile] = 0;
            captured = sideToMove == 'w' ? 'p' : 'P';
        }

        // Promotion
        char placed = p;
        if (m.promotion != 0 && isPawn) {
            placed = sideToMove == 'w' ? Character.toUpperCase(m.promotion) : Character.toLowerCase(m.promotion);
        }
        board[m.toRank][m.toFile] = placed;

        // Castling rook move
        if (isKing && Math.abs(m.toFile - m.fromFile) == 2) {
            if (m.toFile == 6) {
                board[m.fromRank][5] = board[m.fromRank][7];
                board[m.fromRank][7] = 0;
            } else if (m.toFile == 2) {
                board[m.fromRank][3] = board[m.fromRank][0];
                board[m.fromRank][0] = 0;
            }
        }

        // Update castling rights
        if (p == 'K') { wK = false; wQ = false; }
        if (p == 'k') { bK = false; bQ = false; }
        if (m.fromRank == 0 && m.fromFile == 0) wQ = false;
        if (m.fromRank == 0 && m.fromFile == 7) wK = false;
        if (m.fromRank == 7 && m.fromFile == 0) bQ = false;
        if (m.fromRank == 7 && m.fromFile == 7) bK = false;
        if (m.toRank == 0 && m.toFile == 0) wQ = false;
        if (m.toRank == 0 && m.toFile == 7) wK = false;
        if (m.toRank == 7 && m.toFile == 0) bQ = false;
        if (m.toRank == 7 && m.toFile == 7) bK = false;

        // En passant square
        if (isPawn && Math.abs(m.toRank - m.fromRank) == 2) {
            epFile = m.fromFile;
            epRank = (m.fromRank + m.toRank) / 2;
        } else {
            epFile = -1;
            epRank = -1;
        }

        if (isPawn || captured != 0) halfMoveClock = 0;
        else halfMoveClock++;

        if (sideToMove == 'b') fullMoveNumber++;
        sideToMove = (sideToMove == 'w') ? 'b' : 'w';
        return true;
    }

    public synchronized List<Move> generateLegalMoves() {
        List<Move> pseudo = new ArrayList<>();
        char me = sideToMove;
        char opp = me == 'w' ? 'b' : 'w';

        for (int r = 0; r < 8; r++) {
            for (int f = 0; f < 8; f++) {
                char p = board[r][f];
                if (p == 0 || !belongsTo(p, me)) continue;
                char t = Character.toLowerCase(p);
                if (t == 'p') addPawnMoves(pseudo, f, r, me);
                else if (t == 'n') addKnightMoves(pseudo, f, r, me);
                else if (t == 'b') addSliding(pseudo, f, r, me, new int[][]{{1,1},{1,-1},{-1,1},{-1,-1}});
                else if (t == 'r') addSliding(pseudo, f, r, me, new int[][]{{1,0},{-1,0},{0,1},{0,-1}});
                else if (t == 'q') addSliding(pseudo, f, r, me, new int[][]{{1,1},{1,-1},{-1,1},{-1,-1},{1,0},{-1,0},{0,1},{0,-1}});
                else if (t == 'k') addKingMoves(pseudo, f, r, me, opp);
            }
        }

        List<Move> legal = new ArrayList<>(pseudo.size());
        for (Move m : pseudo) {
            ChessGame sim = this.copy();
            sim.applyMove(m, false);
            if (!sim.isKingInCheck(me)) {
                legal.add(m);
            }
        }
        return legal;
    }

    private void addPawnMoves(List<Move> out, int f, int r, char me) {
        int dir = me == 'w' ? 1 : -1;
        int startRank = me == 'w' ? 1 : 6;
        int promoRank = me == 'w' ? 7 : 0;
        int nr = r + dir;
        if (nr >= 0 && nr <= 7) {
            if (board[nr][f] == 0) {
                addPawnTarget(out, f, r, f, nr, promoRank);
                int nnr = r + 2 * dir;
                if (r == startRank && board[nnr][f] == 0) {
                    out.add(new Move(f, r, f, nnr, (char) 0));
                }
            }
            for (int df : new int[]{-1, 1}) {
                int nf = f + df;
                if (nf < 0 || nf > 7) continue;
                char target = board[nr][nf];
                if (target != 0 && !belongsTo(target, me)) {
                    addPawnTarget(out, f, r, nf, nr, promoRank);
                } else if (nf == epFile && nr == epRank) {
                    out.add(new Move(f, r, nf, nr, (char) 0));
                }
            }
        }
    }

    private void addPawnTarget(List<Move> out, int ff, int fr, int tf, int tr, int promoRank) {
        if (tr == promoRank) {
            out.add(new Move(ff, fr, tf, tr, 'q'));
            out.add(new Move(ff, fr, tf, tr, 'r'));
            out.add(new Move(ff, fr, tf, tr, 'b'));
            out.add(new Move(ff, fr, tf, tr, 'n'));
        } else {
            out.add(new Move(ff, fr, tf, tr, (char) 0));
        }
    }

    private void addKnightMoves(List<Move> out, int f, int r, char me) {
        int[][] deltas = {{1,2},{2,1},{2,-1},{1,-2},{-1,-2},{-2,-1},{-2,1},{-1,2}};
        for (int[] d : deltas) {
            int nf = f + d[0], nr = r + d[1];
            if (nf < 0 || nf > 7 || nr < 0 || nr > 7) continue;
            char t = board[nr][nf];
            if (t == 0 || !belongsTo(t, me)) out.add(new Move(f, r, nf, nr, (char) 0));
        }
    }

    private void addSliding(List<Move> out, int f, int r, char me, int[][] dirs) {
        for (int[] d : dirs) {
            int nf = f + d[0], nr = r + d[1];
            while (nf >= 0 && nf <= 7 && nr >= 0 && nr <= 7) {
                char t = board[nr][nf];
                if (t == 0) {
                    out.add(new Move(f, r, nf, nr, (char) 0));
                } else {
                    if (!belongsTo(t, me)) out.add(new Move(f, r, nf, nr, (char) 0));
                    break;
                }
                nf += d[0];
                nr += d[1];
            }
        }
    }

    private void addKingMoves(List<Move> out, int f, int r, char me, char opp) {
        for (int dr = -1; dr <= 1; dr++) {
            for (int df = -1; df <= 1; df++) {
                if (dr == 0 && df == 0) continue;
                int nf = f + df, nr = r + dr;
                if (nf < 0 || nf > 7 || nr < 0 || nr > 7) continue;
                char t = board[nr][nf];
                if (t == 0 || !belongsTo(t, me)) out.add(new Move(f, r, nf, nr, (char) 0));
            }
        }
        // Castling
        if (me == 'w' && r == 0 && f == 4 && !isSquareAttacked(4, 0, opp)) {
            if (wK && board[0][5] == 0 && board[0][6] == 0 && board[0][7] == 'R'
                    && !isSquareAttacked(5, 0, opp) && !isSquareAttacked(6, 0, opp)) {
                out.add(new Move(4, 0, 6, 0, (char) 0));
            }
            if (wQ && board[0][3] == 0 && board[0][2] == 0 && board[0][1] == 0 && board[0][0] == 'R'
                    && !isSquareAttacked(3, 0, opp) && !isSquareAttacked(2, 0, opp)) {
                out.add(new Move(4, 0, 2, 0, (char) 0));
            }
        } else if (me == 'b' && r == 7 && f == 4 && !isSquareAttacked(4, 7, opp)) {
            if (bK && board[7][5] == 0 && board[7][6] == 0 && board[7][7] == 'r'
                    && !isSquareAttacked(5, 7, opp) && !isSquareAttacked(6, 7, opp)) {
                out.add(new Move(4, 7, 6, 7, (char) 0));
            }
            if (bQ && board[7][3] == 0 && board[7][2] == 0 && board[7][1] == 0 && board[7][0] == 'r'
                    && !isSquareAttacked(3, 7, opp) && !isSquareAttacked(2, 7, opp)) {
                out.add(new Move(4, 7, 2, 7, (char) 0));
            }
        }
    }

    public synchronized boolean isKingInCheck(char side) {
        char kingChar = side == 'w' ? 'K' : 'k';
        int kf = -1, kr = -1;
        for (int r = 0; r < 8; r++) {
            for (int f = 0; f < 8; f++) {
                if (board[r][f] == kingChar) {
                    kf = f;
                    kr = r;
                    break;
                }
            }
        }
        if (kf < 0) return false;
        return isSquareAttacked(kf, kr, side == 'w' ? 'b' : 'w');
    }

    private boolean isSquareAttacked(int tf, int tr, char bySide) {
        // Pawn attacks
        int pawnRow = bySide == 'w' ? tr - 1 : tr + 1;
        char pawnChar = bySide == 'w' ? 'P' : 'p';
        if (pawnRow >= 0 && pawnRow <= 7) {
            if (tf - 1 >= 0 && board[pawnRow][tf - 1] == pawnChar) return true;
            if (tf + 1 <= 7 && board[pawnRow][tf + 1] == pawnChar) return true;
        }
        // Knight attacks
        char knightChar = bySide == 'w' ? 'N' : 'n';
        int[][] nd = {{1,2},{2,1},{2,-1},{1,-2},{-1,-2},{-2,-1},{-2,1},{-1,2}};
        for (int[] d : nd) {
            int nf = tf + d[0], nr = tr + d[1];
            if (nf >= 0 && nf <= 7 && nr >= 0 && nr <= 7 && board[nr][nf] == knightChar) return true;
        }
        // King attacks
        char kingChar = bySide == 'w' ? 'K' : 'k';
        for (int dr = -1; dr <= 1; dr++) {
            for (int df = -1; df <= 1; df++) {
                if (dr == 0 && df == 0) continue;
                int nf = tf + df, nr = tr + dr;
                if (nf >= 0 && nf <= 7 && nr >= 0 && nr <= 7 && board[nr][nf] == kingChar) return true;
            }
        }
        // Diagonals
        char bChar = bySide == 'w' ? 'B' : 'b';
        char qChar = bySide == 'w' ? 'Q' : 'q';
        int[][] bd = {{1,1},{1,-1},{-1,1},{-1,-1}};
        for (int[] d : bd) {
            int nf = tf + d[0], nr = tr + d[1];
            while (nf >= 0 && nf <= 7 && nr >= 0 && nr <= 7) {
                char p = board[nr][nf];
                if (p != 0) {
                    if (p == bChar || p == qChar) return true;
                    break;
                }
                nf += d[0];
                nr += d[1];
            }
        }
        // Orthogonals
        char rChar = bySide == 'w' ? 'R' : 'r';
        int[][] rd = {{1,0},{-1,0},{0,1},{0,-1}};
        for (int[] d : rd) {
            int nf = tf + d[0], nr = tr + d[1];
            while (nf >= 0 && nf <= 7 && nr >= 0 && nr <= 7) {
                char p = board[nr][nf];
                if (p != 0) {
                    if (p == rChar || p == qChar) return true;
                    break;
                }
                nf += d[0];
                nr += d[1];
            }
        }
        return false;
    }

    public synchronized String statusSummary() {
        List<Move> legal = generateLegalMoves();
        if (legal.isEmpty()) {
            if (isKingInCheck(sideToMove)) {
                return sideToMove == 'w' ? "Skakmat. Hitam menang." : "Skakmat. Putih menang.";
            }
            return "Remis (pat).";
        }
        return sideToMove == 'w' ? "Giliran Putih" : "Giliran Hitam";
    }

    /**
     * Mengembalikan daftar koordinat petak (file, rank) dalam bentuk indeks 0..63 (rank*8+file)
     * yang berubah saat langkah legal m dimainkan. Dipakai oleh BoardScanner untuk mencocokkan
     * diff layar dengan langkah legal sesungguhnya.
     */
    public synchronized int[] changedSquareMaskForMove(Move m) {
        ChessGame after = this.copy();
        after.applyMove(m, false);
        int[] out = new int[64];
        for (int r = 0; r < 8; r++) {
            for (int f = 0; f < 8; f++) {
                if (this.board[r][f] != after.board[r][f]) {
                    out[r * 8 + f] = 1;
                }
            }
        }
        return out;
    }
}
