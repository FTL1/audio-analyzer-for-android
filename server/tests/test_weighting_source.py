from app.source_classifier import classify
from app.weighting import a_db, c_db, g_db


def test_weighting_tables():
    assert abs(a_db(1000) - 0.0) < 0.15
    assert abs(a_db(100) + 19.1) < 0.3
    assert abs(c_db(1000) - 0.0) < 0.15
    assert abs(c_db(31.5) + 3.0) < 0.3
    assert abs(g_db(10) - 0.0) < 0.15
    assert abs(g_db(1) + 43.0) < 0.4
    assert abs(g_db(20) - 9.0) < 0.4


def test_source_classes():
    fan = classify([(40, 18), (160, 10), (200, 22), (240, 11)], 60, False, True)
    transformer = classify([(120, 20), (240, 16), (360, 12)], 60, True, False)
    pump = classify([(48, 16), (288, 14)], 60, False, False)
    combo = classify([(48, 16), (120, 18), (240, 14), (288, 13)], 60, True, False)
    amb = classify([(50, 20)], 60, False, False)
    print(fan, transformer, pump, combo, amb)
    assert fan["label"] == "fan or drone"
    assert transformer["label"] == "transformer"
    assert pump["label"] == "pump or motor"
    assert combo["label"] == "motor-driven pump with electrical hum"
    assert amb["label"] == "ambiguous"
