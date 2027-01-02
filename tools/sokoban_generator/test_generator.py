"""Regression tests for the standalone Sokoban generator."""

import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import generator as g


class GeneratorTests(unittest.TestCase):
    def test_parse_and_solve_simple_board(self):
        board = g.parse_board(
            "######\n"
            "#    #\n"
            "#@$. #\n"
            "#    #\n"
            "######\n"
        )
        self.assertEqual(1, board.goals_mask.bit_count())
        result = g.solve(board, max_states=1000)
        self.assertIsNotNone(result)
        self.assertEqual(1, result.pushes)
        self.assertEqual("R", result.moves)
        self.assertTrue(result.optimal_search_completed)
        self.assertTrue(board.verify_moves(result.moves))

    def test_static_corner_deadlock_is_rejected(self):
        board = g.parse_board(
            "######\n"
            "#$   #\n"
            "#    #\n"
            "# @ .#\n"
            "######\n"
        )
        self.assertIsNone(g.solve(board, max_states=1000))

    def test_generated_contracts_and_solution_replay(self):
        puzzle = g.generate_puzzle(
            width=8,
            height=8,
            seed=42,
            attempts=12,
            max_states=1000,
        )
        self.assertEqual(8, puzzle.width)
        self.assertEqual(8, puzzle.height)
        self.assertGreater(puzzle.crates_count, 0)
        self.assertGreater(puzzle.walls_count, 0)
        self.assertGreater(puzzle.pits_count, 0)
        self.assertEqual(
            puzzle.obstacles_count, puzzle.walls_count + puzzle.pits_count
        )
        self.assertGreater(puzzle.solution.pushes, 0)
        self.assertGreaterEqual(puzzle.solution.turns, 2)

        board = g.parse_board(puzzle.ascii)
        self.assertEqual(puzzle.walls_mask, board.walls_mask)
        self.assertEqual(puzzle.pits_mask, board.pits_mask)
        self.assertEqual(puzzle.goals_mask, board.goals_mask)
        self.assertEqual(puzzle.crates_mask, board.crates_mask)
        self.assertEqual(puzzle.player, board.player)
        self.assertEqual(0, board.crates_mask & board.goals_mask)
        self.assertEqual(puzzle.crates_count, board.crates_mask.bit_count())
        self.assertEqual(puzzle.crates_count, board.goals_mask.bit_count())
        self.assertNotIn("*", puzzle.ascii)
        self.assertNotIn("+", puzzle.ascii)
        self.assertTrue(board.verify_moves(puzzle.solution.moves))
        self.assertEqual(
            board.floor_mask, board.reachable(board.player, 0),
            "the playable floor must stay connected",
        )
        lines = puzzle.ascii.splitlines()
        self.assertEqual(10, len(lines))
        self.assertTrue(all(len(line) == 10 for line in lines))

    def test_generation_is_deterministic_for_seed(self):
        first = g.generate_puzzle(
            width=8,
            height=8,
            seed=17,
            attempts=8,
            max_states=800,
        )
        second = g.generate_puzzle(
            width=8,
            height=8,
            seed=17,
            attempts=8,
            max_states=800,
        )
        self.assertEqual(first.to_dict(), second.to_dict())

    def test_larger_board_is_non_boring(self):
        puzzle = g.generate_puzzle(
            width=14,
            height=14,
            seed=5,
            attempts=8,
            max_states=800,
            objective="pushes",
        )
        self.assertEqual(14, puzzle.width)
        self.assertEqual(14, puzzle.height)
        self.assertEqual(16, len(puzzle.ascii.splitlines()[0]))
        self.assertGreaterEqual(puzzle.obstacles_count, 8)
        self.assertGreaterEqual(puzzle.crates_count, 5)
        self.assertGreaterEqual(puzzle.solution.pushes, 8)
        board = g.parse_board(puzzle.ascii)
        self.assertTrue(board.verify_moves(puzzle.solution.moves))
        self.assertEqual(0, board.crates_mask & board.goals_mask)

    def test_no_pits_option(self):
        puzzle = g.generate_puzzle(
            width=8,
            height=8,
            seed=42,
            attempts=8,
            max_states=800,
            pits=False,
        )
        self.assertEqual(0, puzzle.pits_count)
        self.assertNotIn("x", puzzle.ascii)
        board = g.parse_board(puzzle.ascii)
        self.assertTrue(board.verify_moves(puzzle.solution.moves))

    def test_invalid_arguments(self):
        with self.assertRaises(ValueError):
            g.generate_puzzle(width=3, height=8)
        with self.assertRaises(ValueError):
            g.generate_puzzle(width=8, height=8, crates=40)
        with self.assertRaises(ValueError):
            g.generate_puzzle(width=10, height=10, shape="nope")

    def test_irregular_shape_respects_move_cap_and_optimality(self):
        puzzle = g.generate_puzzle(
            width=10,
            height=10,
            crates=3,
            seed=10,
            attempts=12,
            max_states=2000,
            min_moves=50,
            max_moves=100,
            min_pushes=14,
            min_turns=5,
            min_push_dirs=4,
            shape="l",
            objective="pushes",
            require_optimal=True,
        )
        self.assertEqual("l", puzzle.shape)
        self.assertTrue(puzzle.solution.optimal_search_completed)
        self.assertGreaterEqual(puzzle.solution.moves_count, 50)
        self.assertLessEqual(puzzle.solution.moves_count, 100)
        self.assertGreaterEqual(len(set(puzzle.solution.push_dirs)), 4)
        board = g.parse_board(puzzle.ascii)
        self.assertTrue(board.verify_moves(puzzle.solution.moves))
        self.assertEqual(board.floor_mask, board.reachable(board.player, 0))
        # L-shape walls off its top-right corner, so less floor than a full 10x10
        self.assertLess(board.floor_mask.bit_count(), 100)

    def test_move_optimal_solver_matches_bruteforce(self):
        import collections

        def brute(board):
            start = (board.crates_mask, board.player)
            q = collections.deque([(board.crates_mask, board.player, 0)])
            seen = {start}
            while q:
                crates, pl, dist = q.popleft()
                if crates == board.goals_mask:
                    return dist
                for d in range(4):
                    nb = board.neighbors[pl][d]
                    if nb < 0:
                        continue
                    nc = crates
                    if crates & (1 << nb):
                        dest = board.neighbors[nb][d]
                        if dest < 0 or (crates & (1 << dest)):
                            continue
                        nc = (crates & ~(1 << nb)) | (1 << dest)
                    key = (nc, nb)
                    if key in seen:
                        continue
                    seen.add(key)
                    q.append((nc, nb, dist + 1))
            return None

        for seed in (1, 3):
            puzzle = g.generate_puzzle(
                width=6,
                height=6,
                crates=3,
                seed=seed,
                attempts=8,
                max_states=2000,
                objective="pushes",
            )
            board = g.parse_board(puzzle.ascii)
            result = g.solve_moves(board, max_states=200000)
            self.assertIsNotNone(result)
            self.assertTrue(board.verify_moves(result.moves))
            self.assertEqual(brute(board), len(result.moves))

    def test_moves_objective_reports_optimal_and_min_pushes(self):
        puzzle = g.generate_puzzle(
            width=6,
            height=6,
            crates=3,
            seed=1,
            attempts=8,
            max_states=2000,
            objective="moves",
            require_optimal=True,
        )
        self.assertTrue(puzzle.moves_optimal)
        self.assertIsNotNone(puzzle.min_pushes)
        self.assertLessEqual(puzzle.solution.moves_count, puzzle.min_pushes * 10)
        board = g.parse_board(puzzle.ascii)
        self.assertTrue(board.verify_moves(puzzle.solution.moves))

    def test_max_moves_filter_rejects_everything_when_too_tight(self):
        with self.assertRaises(RuntimeError):
            g.generate_puzzle(
                width=10,
                height=10,
                crates=3,
                seed=1,
                attempts=2,
                max_states=500,
                max_moves=5,
            )


if __name__ == "__main__":
    unittest.main()
