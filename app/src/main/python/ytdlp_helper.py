# Monkeypatch subprocess and os execution methods before importing anything else
# to prevent seccomp/fork crashes on Android.
import sys
import os
import subprocess

def mock_disabled(*args, **kwargs):
    raise OSError("Subprocess execution is disabled on Android to prevent crashes")

# Monkeypatch subprocess.Popen
class MockPopen:
    def __init__(self, *args, **kwargs):
        raise OSError("Subprocess execution is disabled on Android to prevent crashes")
subprocess.Popen = MockPopen

# Monkeypatch os execution methods
os.system = mock_disabled
os.popen = mock_disabled
if hasattr(os, 'spawnl'): os.spawnl = mock_disabled
if hasattr(os, 'spawnle'): os.spawnle = mock_disabled
if hasattr(os, 'spawnv'): os.spawnv = mock_disabled
if hasattr(os, 'spawnve'): os.spawnve = mock_disabled
if hasattr(os, 'fork'): os.fork = mock_disabled

import yt_dlp
import traceback

def get_direct_url(video_url):
    ydl_opts = {
        'skip_download': True,
        'quiet': True,
        'no_warnings': True,
        'check_formats': False,  # Avoid probing formats or executing external check tools
        'cachedir': False,       # Avoid permission issues with caching
        'noplaylist': True,
        'ignoreerrors': True,
    }
    try:
        with yt_dlp.YoutubeDL(ydl_opts) as ydl:
            info_dict = ydl.extract_info(video_url, download=False)
            
            # 1. Try to find direct url at the top level of info_dict
            if 'url' in info_dict and info_dict['url']:
                return info_dict['url']
                
            # 2. Extract best formats
            if 'formats' in info_dict and info_dict['formats']:
                formats = info_dict['formats']
                
                # Filter formats with direct URLs, preferring video + audio progressive mp4 formats
                valid_formats = [f for f in formats if f.get('url') and f.get('acodec') != 'none' and f.get('vcodec') != 'none']
                
                # If no progressive format found, just use formats with URLs
                if not valid_formats:
                    valid_formats = [f for f in formats if f.get('url')]
                    
                if valid_formats:
                    # Sort formats by quality/resolution or bitrate
                    # Eporner formats typically have a 'height' property (e.g., 240, 360, 480, 720, 1080)
                    valid_formats.sort(key=lambda x: (x.get('height') or 0, x.get('tbr') or 0))
                    # Return the best quality URL (the last one after sorting)
                    return valid_formats[-1]['url']
                    
            return ""
    except Exception as e:
        print(f"Error in yt-dlp URL extraction: {e}")
        traceback.print_exc()
        return f"ERROR: {str(e)}"

def get_video_formats(video_url):
    ydl_opts = {
        'skip_download': True,
        'quiet': True,
        'no_warnings': True,
        'check_formats': False,  # Avoid probing formats or executing external check tools
        'cachedir': False,       # Avoid permission issues with caching
        'noplaylist': True,
        'ignoreerrors': True,
    }
    try:
        with yt_dlp.YoutubeDL(ydl_opts) as ydl:
            info_dict = ydl.extract_info(video_url, download=False)
            
            formats_dict = {}
            if 'formats' in info_dict and info_dict['formats']:
                formats = info_dict['formats']
                for f in formats:
                    url = f.get('url')
                    if not url:
                        continue
                    
                    height = f.get('height')
                    format_id = f.get('format_id')
                    format_note = f.get('format_note')
                    
                    label = ""
                    if height:
                        label = f"{height}p"
                    elif format_note:
                        label = format_note
                    elif format_id:
                        label = format_id
                    else:
                        continue
                        
                    # Normalize labels
                    if "1080" in label:
                        label = "1080p"
                    elif "720" in label:
                        label = "720p"
                    elif "480" in label:
                        label = "480p"
                    elif "360" in label:
                        label = "360p"
                    elif "240" in label:
                        label = "240p"
                    elif "320" in label:
                        label = "320p"
                    elif "420" in label:
                        label = "420p"
                    
                    is_progressive = f.get('acodec') != 'none' and f.get('vcodec') != 'none'
                    if label not in formats_dict or is_progressive:
                        formats_dict[label] = url
                        
            if not formats_dict and 'url' in info_dict and info_dict['url']:
                formats_dict['default'] = info_dict['url']
                
            # Form list "label||url" joined by "&&"
            result_list = []
            for k, v in formats_dict.items():
                result_list.append(f"{k}||{v}")
            return "&&".join(result_list)
    except Exception as e:
        print(f"Error in yt-dlp format extraction: {e}")
        traceback.print_exc()
        return f"ERROR: {str(e)}"


