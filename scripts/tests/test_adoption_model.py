import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import adoption_model as m  # noqa: E402


def test_single_vehicle_detection_equals_share():
    assert abs(m.detect_probability(0.2, 1) - 0.2) < 1e-12


def test_bigger_pile_is_detected_more_often():
    assert m.detect_probability(0.05, 18) > m.detect_probability(0.05, 3) > m.detect_probability(0.05, 1)


def test_bounds():
    assert m.detect_probability(0, 18) == 0
    assert m.detect_probability(1, 1) == 1
    assert m.warned_of_next(0.1, 100) == 10
