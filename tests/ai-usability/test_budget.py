import unittest

from agent.budget import Budget, BudgetExceeded


class Clock:
    def __init__(self):
        self.now = 100.0

    def __call__(self):
        return self.now


class BudgetTest(unittest.TestCase):
    def test_action_limit(self):
        b = Budget(max_actions=2, clock=Clock()).start()
        b.check()
        b.record_action()
        b.check()
        b.record_action()
        with self.assertRaises(BudgetExceeded) as ctx:
            b.check()
        self.assertIn("action budget", ctx.exception.reason)

    def test_time_limit(self):
        clock = Clock()
        b = Budget(max_seconds=30, clock=clock).start()
        clock.now += 29
        b.check()
        clock.now += 2
        with self.assertRaises(BudgetExceeded) as ctx:
            b.check()
        self.assertIn("time budget", ctx.exception.reason)

    def test_cost_limit_only_applies_to_paid_policies(self):
        b = Budget(max_cost_usd=0.5, clock=Clock()).start()
        b.add_cost(0.6)
        b.check(paid_policy=False)
        with self.assertRaises(BudgetExceeded) as ctx:
            b.check(paid_policy=True)
        self.assertIn("cost budget", ctx.exception.reason)

    def test_start_resets_counters(self):
        b = Budget(max_actions=1, clock=Clock()).start()
        b.record_action()
        b.add_cost(1)
        b.start()
        b.check()
        self.assertEqual((b.actions, b.cost_usd), (0, 0.0))


if __name__ == "__main__":
    unittest.main()
