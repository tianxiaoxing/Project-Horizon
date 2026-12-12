# SPDX-License-Identifier: MIT
"""Optional local conversion of two user-supplied qlaunch 23.5.0 resources.
Only the exact inputs inspected for this build have the offsets below.
No game images, firmware installations or credentials are required here.
"""
from pathlib import Path
from hashlib import sha256
import struct
import sys
import wave

source, output = map(Path, sys.argv[1:])


def checked(name, digest):
    data = (source / name).read_bytes()
    if sha256(data).hexdigest() != digest:
        raise ValueError("Unrecognized menu resource: " + name)
    return data


def sarc(src):
    assert src[:4]==b'Yaz0'
    n=int.from_bytes(src[4:8],'big')
    dest=bytearray();i=16
    while len(dest)<n:
        code=src[i];i+=1
        for bit in range(7,-1,-1):
            if len(dest)>=n:break
            if (code>>bit)&1:
                dest.append(src[i]);i+=1
            else:
                d,l=((src[i]&15)<<8)+src[i+1]+1,src[i]>>4;i+=2
                if not l:l=src[i]+18;i+=1
                else:l+=2
                for _ in range(l):dest.append(dest[-d])
    b=bytes(dest)
    assert b[:4]==b'SARC'
    b0=struct.unpack_from('<I',b,12)[0]
    count=struct.unpack_from('<H',b,26)[0]
    out={}
    for j in range(count):
        _,q,f,g=struct.unpack_from('<4I',b,32+j*16)
        v=40+count*16+(q&0xffffff)*4
        out[b[v:b.index(b'\0',v)].decode()]=b[b0+f:b0+g]
    return out


def u32(blob, pos):
    return struct.unpack_from('<I', blob, pos)[0]


def decode(blob, ch, count):
    # FWAV channel references are relative to their own table.
    ri = 92 + u32(blob, 100 + 8*ch)
    start = u32(blob, 36) + 8 + u32(blob, ri+4)
    if blob[72] == 1:
        return struct.unpack_from('<%dh' % count, blob, start)
    if blob[72] != 2:
        raise ValueError("Unknown wave encoding")
    co = struct.unpack_from('<16h', blob, ri + u32(blob, ri+12))
    pcm = []
    a = b = 0
    for i in range(count):
        block = start + 8*(i//14)
        coef = 2*(blob[block] >> 4)
        scale = 1 << (blob[block] & 15)
        byte = blob[block+1+(i%14)//2]
        nibble = byte & 15 if i%2 else byte >> 4
        delta = (nibble if nibble < 8 else nibble-16)*scale
        val = delta + ((co[coef]*a + co[coef+1]*b + 1024) >> 11)
        a, b = max(-32768, min(32767, val)), a
        pcm.append(a)
    return pcm


def sound(name, sound_id):
    # FSAR sound -> FGRP file -> FWSD note -> FWAR waveform.
    table = 0x47a8
    sound = table + u32(audio, table+8+8*sound_id)
    bank = banks[u32(audio, sound)]
    notes = bank + 40 + u32(audio, bank+52)
    note = notes + u32(audio, notes+8+8*u32(audio, sound+80))
    index = u32(audio, bank+64+8*u32(audio, note+132))
    war = banks[17]
    info = war + u32(audio, war+24) + 8
    start = war + u32(audio, war+36) + 8 + u32(audio, info+8+12*index)
    if audio[start:start+4] != b'FWAV':
        raise ValueError(name)
    blob = audio[start:start+u32(audio, start+12)]
    count = u32(blob, 84)
    channels = u32(blob, 92)
    pcm = [decode(blob, k, count) for k in range(channels)]
    peak = max(abs(x) for channel in pcm for x in channel)
    if not peak or peak >= 32768 and sum(abs(x)>=32767 for x in pcm[0])>count//100:
        raise ValueError("Invalid wave " + name)
    # Preserve the waveform, allow headroom and make short clicks audible on phones.
    gain = min(4, 26000 / peak)
    samples = [round(x*gain) for frame in zip(*pcm) for x in frame]
    with wave.open(str(output / ('ui-'+name+'.wav')), 'wb') as f:
        f.setparams((channels, 2, u32(blob, 76), count, 'NONE', ''))
        f.writeframes(struct.pack('<%dh' % len(samples), *samples))
    print(name, sound_id, index, count, channels, peak)


audio = checked('qlaunch.bfsar','926ad808e3d34192ab9feb9d25f77ce4ecf94c5fa9023cc026b218207ef2f898')
banks = {}
for i in range(14):
    ptr = 0xb088 + u32(audio, 0xb090+8*i)
    banks[u32(audio, ptr)] = 0xb1e8 + u32(audio, ptr+8)
# GameIconFocus / BtnDecide / FooterDecideBack / KeyError / GameIconDecide /
# StartupMenu_Game / ToggleBtnOn / ToggleBtnOff / DialogOpen / StartupSet
for cue, sid in zip(('move','ok','back','error','launch','return','on','off','dialog','settings'),
                    (8,193,208,206,9,165,196,197,214,169)):
    sound(cue, sid)

menu = sarc(checked('ResidentMenu.szs','cb4bf8c3a84d79d39655ac2e9777807793f66d0afd9cefd1f967308df3b92135'))
# Store the unmodified FLAN files. Android evaluates their pane curves at display time.
for name in ('RdtBtnIconGame_DecideTouch','RdtBtnIconGame_DecideKey','RdtBtnSet_DecideTouch','Waiticon_Wait'):
    (output/(name+'.bflan')).write_bytes(menu['anim/'+name+'.bflan'])
# Keep the texture data in its original block-linear layout.
atlas = menu['timg/__Combined.bntx']
for i in range(u32(atlas,36)):
    ptr = u32(atlas, u32(atlas,40)+8*i)
    label = u32(atlas, ptr+96)
    name = atlas[label+2:atlas.index(b'^',label+2)].decode('ascii')
    if name not in ('waiticon_00','IcoBtnPlusRev_24','IcoGameCardIn_64','IcoBattM_64'):
        continue
    start = u32(atlas, u32(atlas, ptr+112))
    (output/(name+'.brti')).write_bytes(atlas[ptr:ptr+96]+atlas[start:start+u32(atlas,ptr+80)])
