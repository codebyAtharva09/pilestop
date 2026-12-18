Hindi alert clips go here as mp3: confirmed_500, confirmed_1000, confirmed_2000, confirmed_3000.
Generate them once with Amazon Polly (Kajal, neural, hi-IN):

    python scripts/render_clips.py --region ap-south-1

The app plays a synthesised two-tone chime itself (possible_chime), and falls back to the chime
alone if a clip is missing, so a missing mp3 never means a silent alert.
