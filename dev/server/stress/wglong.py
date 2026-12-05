import sys, importlib.util
p = str(__import__('pathlib').Path(__file__).resolve().parents[1] / 'wg.py')
spec = importlib.util.spec_from_file_location("wg", p); wg = importlib.util.module_from_spec(spec); spec.loader.exec_module(wg)
wg.ms.BOOT_TIMEOUT = 1800
sys.argv = [p] + sys.argv[1:]
sys.exit(wg.main())
